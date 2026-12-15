package org.spiderflow.core;

import com.alibaba.ttl.TtlRunnable;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.math.NumberUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spiderflow.concurrent.*;
import org.spiderflow.concurrent.SpiderFlowThreadPoolExecutor.SubThreadPoolExecutor;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.context.SpiderContextHolder;
import org.spiderflow.core.executor.shape.LoopExecutor;
import org.spiderflow.core.executor.shape.PagePolicy;
import org.spiderflow.core.model.SpiderFlow;
import org.spiderflow.core.service.FlowNoticeService;
import org.spiderflow.core.utils.ExecutorsUtils;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.core.utils.SpiderFlowUtils;
import org.spiderflow.enums.FlowNoticeType;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.listener.SpiderListener;
import org.spiderflow.model.SpiderNode;
import org.spiderflow.model.SpiderOutput;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.lang.reflect.Array;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * 爬虫的核心类
 *
 * @author jmxd
 */
@Component
public class Spider {

	@Autowired(required = false)
	private List<SpiderListener> listeners;

	@Value("${spider.thread.max:64}")
	private Integer totalThreads;

	@Value("${spider.thread.default:8}")
	private Integer defaultThreads;

	@Value("${spider.detect.dead-cycle:5000}")
	private Integer deadCycle;
	
	@Autowired
	private FlowNoticeService flowNoticeService;

	public static SpiderFlowThreadPoolExecutor executorInstance;

	private static final ThreadLocal<LocalExecution> LOCAL_EXECUTION = new ThreadLocal<>();

	private static final String ATOMIC_DEAD_CYCLE = "__atomic_dead_cycle";

	private static Logger logger = LoggerFactory.getLogger(Spider.class);

	@PostConstruct
	private void init() {
		executorInstance = new SpiderFlowThreadPoolExecutor(totalThreads);
	}

	public List<SpiderOutput> run(SpiderFlow spiderFlow, SpiderContext context, Map<String, Object> variables) {
		if (variables == null) {
			variables = new HashMap<>();
		}
		SpiderNode root = SpiderFlowUtils.loadXMLFromString(spiderFlow.getXml());
		// 流程开始通知
		flowNoticeService.sendFlowNotice(spiderFlow, FlowNoticeType.startNotice);
		executeRoot(root, context, variables);
		// 流程结束通知
		flowNoticeService.sendFlowNotice(spiderFlow, FlowNoticeType.endNotice);
		return context.getOutputs();
	}

	public List<SpiderOutput> run(SpiderFlow spiderFlow, SpiderContext context) {
		return run(spiderFlow, context, new HashMap<>());
	}

	public void runWithTest(SpiderNode root, SpiderContext context) {
		runWithTest(root, context, null, new HashMap<>());
	}

	public void runWithTest(SpiderNode root, SpiderContext context, SpiderNode entry, Map<String, Object> input) {
		//将上下文存到ThreadLocal里，以便后续使用
		SpiderContextHolder.set(context);
		//死循环检测的计数器（死循环检测只在测试时有效）
		AtomicInteger executeCount = new AtomicInteger(0);
		//存入到上下文中，以供后续检测
		context.put(ATOMIC_DEAD_CYCLE, executeCount);
		//执行根节点
		try {
			executeRoot(root, context, input, entry);
		} finally {
			SpiderContextHolder.remove();
		}
		//当爬虫任务执行完毕时,判断是否超过预期
		if (executeCount.get() > deadCycle) {
			logger.error("检测到可能出现死循环,测试终止");
		} else {
			logger.info("测试完毕！");
		}
	}

	/**
	 * 执行根节点
	 */
	private void executeRoot(SpiderNode root, SpiderContext context, Map<String, Object> variables) {
		executeRoot(root, context, variables, null);
	}

	private void executeRoot(SpiderNode root, SpiderContext context, Map<String, Object> variables, SpiderNode entry) {
		//获取当前流程执行线程数
		int nThreads = NumberUtils.toInt(root.getStringJsonValue(ShapeExecutor.THREAD_COUNT), defaultThreads);
		String strategy = root.getStringJsonValue("submit-strategy");
		ThreadSubmitStrategy submitStrategy;
		//选择提交策略，这里一定要使用new,不能与其他实例共享
		if("linked".equalsIgnoreCase(strategy)){
			submitStrategy = new LinkedThreadSubmitStrategy();
		}else if("child".equalsIgnoreCase(strategy)){
			submitStrategy = new ChildPriorThreadSubmitStrategy();
		}else if("parent".equalsIgnoreCase(strategy)){
			submitStrategy = new ParentPriorThreadSubmitStrategy();
		}else{
			submitStrategy = new RandomThreadSubmitStrategy();
		}
		int window = context.isTargetedTest() ? 1 : Math.max(1, Math.min(nThreads, totalThreads));
		SubThreadPoolExecutor pool = executorInstance.createSubThreadPoolExecutor(window,submitStrategy);
		context.setRootNode(root);
		context.setThreadPool(pool);
		if(listeners != null){
			listeners.forEach(listener -> listener.beforeStart(context));
		}
		Comparator<SpiderNode> comparator = submitStrategy.comparator();
		Queue<Future<?>> queue = context.getFutureQueue();
		Deque<BooleanSupplier> loops = context.pendingLoops();
		try {
			if(entry == null){
				executeNode(null, root, context, variables);
			}else{
				// 快照已经包含当前行和下标，重放时不再展开目标节点的循环
				ShapeExecutor executor = ExecutorsUtils.get(entry.getStringJsonValue("shape"));
				if(executor == null){
					throw new IllegalArgumentException("当前节点没有可用的执行器");
				}
				submit(new SpiderTask(entry, new HashMap<>(variables), executor), context, null);
			}
			while(!queue.isEmpty() || context.isRunning() && (!loops.isEmpty() || !context.joinCache().isEmpty())){
				try {
					if(context.control().awaitReady()){
						releaseJoins(context, null);
						fillLoops(loops, queue, window, context);
					}
					if(queue.isEmpty()){
						if(context.isRunning() && !context.joinCache().isEmpty()){
							throw new IllegalStateException("汇合节点相互等待，请检查流程连线");
						}
						break;
					}
					pool.awaitCompletion(queue);
					Future<?> selected = null;
					SpiderTask task = null;
					for(Future<?> future : queue){
						if(future.isDone()){
							SpiderTask candidate = (SpiderTask) future.get();
							if(task == null || comparator.compare(task.node, candidate.node) <= 0){
								selected = future;
								task = candidate;
							}
						}
					}
					if(selected == null){
						continue;
					}
					queue.remove(selected);
					task.node.decrement();
					if(!context.isRunning() || task.skipped){
						continue;
					}
					if(task.variables.get("ex") instanceof Throwable || task.executor.allowExecuteNext(task.node, context, task.variables)){
						boolean scheduled = executeNextNodes(task.node, context, task.variables);
						if(!scheduled && task.variables.get("ex") instanceof Throwable error){
							fail(context, task.node, error);
						}
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					fail(context, root, e);
					break;
				} catch (ExecutionException | RuntimeException e) {
					fail(context, root, e);
					break;
				}
			}
		} finally {
			pool.awaitTermination();
			context.joinCache().clear();
			loops.clear();
			queue.clear();
			if(listeners != null){
				listeners.forEach(listener -> listener.afterEnd(context));
			}
		}
		if(context.getFailure() != null){
			throw context.getFailure();
		}
	}

	// 等下游腾出位置再取下一条，嵌套循环优先消费内层
	private void fillLoops(Deque<BooleanSupplier> loops, Queue<?> queue, int window, SpiderContext context){
		while(context.isRunning() && queue.size() < window && !loops.isEmpty()){
			BooleanSupplier cursor = loops.removeFirst();
			if(cursor.getAsBoolean()){
				loops.addFirst(cursor);
			}
		}
	}

	public Boolean executePage(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		return executePage(node, context, variables, null);
	}

	public Boolean executePage(SpiderNode node, SpiderContext context, Map<String, Object> variables, PagePolicy policy) {
		LocalExecution scope = new LocalExecution(node);
		scope.pageNumber = variables.get("pageNumber");
		scope.policy = policy;
		executeLocal(scope, context, () -> executeNextNodes(node, context, variables));
		if(!context.isRunning() || scope.parent != null && scope.parent.stopped){
			return null;
		}
		if(scope.stopped || scope.finishPage){
			return false;
		}
		if("count".equals(node.getStringJsonValue("stopMode"))){
			return true;
		}
		if(scope.hasNext == null){
			throw new IllegalStateException(policy != null && policy.automatic()
					? "本页未经过指定的判定节点" : "当前页未执行分页判定节点");
		}
		return scope.hasNext;
	}

	public boolean executeIteration(SpiderNode node, SpiderContext context, Map<String, Object> variables, int row) {
		LocalExecution scope = new LocalExecution(node);
		scope.row = row;
		executeLocal(scope, context, () -> executeNextNodes(node, context, variables));
		return !scope.stopped || scope.continueLoop;
	}

	public void executeProcess(SpiderNode node, SpiderNode root, SpiderContext context, Map<String, Object> variables) {
		executeLocal(new LocalExecution(node), context, () -> executeNode(null, root, context, variables));
	}

	// 分页、逐条循环和同步子流程共用局部队列，嵌套执行时只清理目标范围内的待执行任务
	private void executeLocal(LocalExecution scope, SpiderContext context, Runnable start) {
		LOCAL_EXECUTION.set(scope);
		try {
			start.run();
			scope.started = true;
			IllegalStateException firstFailure = null;
			while(context.isRunning() && !scope.stopped && (!scope.tasks.isEmpty() || !scope.loops.isEmpty() || !scope.joinCache.isEmpty())){
				if(firstFailure == null){
					releaseJoins(context, scope);
				}else{
					scope.joinCache.clear();
				}
				if(scope.tasks.isEmpty() && scope.loops.isEmpty()){
					if(!scope.joinCache.isEmpty()){
						throw new IllegalStateException("汇合节点相互等待，请检查流程连线");
					}
					break;
				}
				fillLoops(scope.loops, scope.tasks, 1, context);
				SpiderTask task = scope.tasks.removeFirst();
				task.runnable.run();
				decrement(task.node, scope);
				if(!context.isRunning() || scope.stopped){
					break;
				}
				if(task.skipped){
					if(scope.policy != null && scope.policy.observes(task.node)){
						scope.finishPage = true;
					}
					continue;
				}
				if(task.variables.get("ex") instanceof Throwable failure){
					// 与普通调度使用同一套连线判定，未命中任何处理路径时保留原始异常
					boolean scheduled = executeNextNodes(task.node, context, task.variables);
					if(!scheduled && firstFailure == null){
						firstFailure = new IllegalStateException("处理节点「" + task.node.getNodeName() + "」失败", failure);
					}
					continue;
				}
				if(scope.policy != null && scope.policy.observes(task.node)){
					if(scope.hasNext != null){
						throw new IllegalStateException("判定位置每页应只执行一次，请选择循环之前的节点");
					}
					scope.hasNext = scope.policy.hasNext(task.variables);
				}
				if(task.executor.allowExecuteNext(task.node, context, task.variables)){
					executeNextNodes(task.node, context, task.variables);
				}
			}
			if(context.isRunning() && firstFailure != null){
				throw firstFailure;
			}
		} finally {
			if(scope.parent == null){
				LOCAL_EXECUTION.remove();
			}else{
				LOCAL_EXECUTION.set(scope.parent);
			}
		}
	}

	private static LocalExecution findScope(String shape) {
		for(LocalExecution scope = LOCAL_EXECUTION.get(); scope != null; scope = scope.parent){
			if(shape.equals(scope.entry.getStringJsonValue("shape"))){
				return scope;
			}
		}
		return null;
	}

	public static void control(SpiderContext context, String action, String reason) {
		logger.info("流程控制 {} {}", action, reason);
		if("branch".equals(action)){
			return;
		}
		if("stop".equals(action) || "fail".equals(action)){
			if("fail".equals(action)){
				context.setFailure(new IllegalStateException(StringUtils.defaultIfBlank(reason, "任务标记为失败")));
				context.setRunning(false);
			}else{
				context.completeByControl();
			}
			context.stop();
			if(context.getFailure() != null){
				throw context.getFailure();
			}
			return;
		}
		String shape = switch(action){
			case "continue", "break" -> "loop";
			case "finishPage", "endPage" -> "pagination";
			case "return" -> "process";
			default -> throw new IllegalArgumentException("未知控制动作：" + action);
		};
		LocalExecution target = findScope(shape);
		if(target == null){
			throw new IllegalStateException("找不到对应执行范围，请检查分页、逐条循环或同步子流程配置");
		}
		if("finishPage".equals(action)){
			target.finishPage = true;
			return;
		}
		target.continueLoop = "continue".equals(action);
		for(LocalExecution scope = LOCAL_EXECUTION.get(); scope != target.parent; scope = scope.parent){
			scope.stopped = true;
		}
	}

	public static void setPageDecision(boolean hasNext) {
		LocalExecution page = findScope("pagination");
		if(page == null){
			throw new IllegalStateException("分页判定节点需要在分页采集的页内分支执行");
		}
		if(!"manual".equals(page.entry.getStringJsonValue("stopMode", "manual"))){
			throw new IllegalStateException("使用分页判定节点时，请将分页采集设置为手动判定");
		}
		if(page.hasNext != null){
			throw new IllegalStateException("每页只能执行一次分页判定");
		}
		page.hasNext = hasNext;
	}

	public static void deferJoin(SpiderContext context, SpiderNode node, Map<String, Object> variables){
		LocalExecution scope = LOCAL_EXECUTION.get();
		var waiting = scope == null ? context.joinCache() : scope.joinCache;
		waiting.computeIfAbsent(node, key -> new HashMap<>()).putAll(variables);
	}

	// 末条记录可能被过滤或跳过，不能只在到达汇合节点时检查上游
	private void releaseJoins(SpiderContext context, LocalExecution scope){
		var waiting = scope == null ? context.joinCache() : scope.joinCache;
		while(!waiting.isEmpty() && context.isRunning() && (scope == null || !scope.stopped)){
			SpiderNode ready = null;
			for(SpiderNode join : waiting.keySet()){
				// 上游尚未放行的汇合节点也属于待处理任务
				if(join.isDone(node -> (scope == null ? node.pending() : scope.pending.containsKey(node))
						|| node != join && waiting.containsKey(node))){
					ready = join;
					break;
				}
			}
			if(ready == null){
				return;
			}
			executeNextNodes(ready, context, waiting.remove(ready));
		}
	}

	/**
	 * 执行下一级节点
	 */
	private boolean executeNextNodes(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		boolean scheduled = false;
		List<SpiderNode> nextNodes = node.getNextNodes();
		if (nextNodes != null) {
			for (SpiderNode nextNode : nextNodes) {
				if(!context.isRunning() || !context.includeTestNode(nextNode)){
					continue;
				}
				if("pagination".equals(node.getStringJsonValue("shape"))){
					LocalExecution page = LOCAL_EXECUTION.get();
					boolean pageEntry = page != null && page.entry == node && !page.started;
					if(pageEntry == nextNode.isAfterPagination(node.getNodeId())){
						context.traceEdge(node, nextNode, nextNode.getCondition(node.getNodeId()), "pagination-phase", null);
						continue;
					}
				}
				scheduled |= scheduleNode(node, nextNode, context, variables);
			}
		}
		return scheduled;
	}

	/**
	 * 执行节点
	 */
	public void executeNode(SpiderNode fromNode, SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		scheduleNode(fromNode, node, context, variables);
	}

	private boolean scheduleNode(SpiderNode fromNode, SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		LocalExecution page = LOCAL_EXECUTION.get();
		for(LocalExecution scope = page; scope != null; scope = scope.parent){
			if(scope.started && scope.entry == node){
				throw new IllegalStateException("局部分支不能回连到执行入口：" + node.getNodeName());
			}
		}
		String shape = node.getStringJsonValue("shape");
		if (StringUtils.isBlank(shape)) {
			return executeNextNodes(node, context, variables);
		}
		//判断箭头上的条件，如果不成立则不执行
		if (!executeCondition(fromNode, node, variables, context)) {
			return false;
		}
		logger.debug("执行节点[{}:{}]", node.getNodeName(), node.getNodeId());
		//找到对应的执行器
		ShapeExecutor executor = ExecutorsUtils.get(shape);
		if (executor == null) {
			logger.error("执行失败,找不到对应的执行器:{}", shape);
			IllegalStateException failure = new IllegalStateException("找不到节点执行器：" + shape);
			tracePreparationFailure(node, context, variables, failure);
			if(page != null){
				throw failure;
			}
			fail(context, node, failure);
			return false;
		}
		String expression = executor instanceof LoopExecutor && LoopExecutor.serial(node)
				? null : node.getStringJsonValue(ShapeExecutor.LOOP_COUNT);
		Map<String, Object> input = new HashMap<>();
		if(fromNode == null || node.isTransmitVariable(fromNode.getNodeId())){
			input.putAll(variables);
		}
		if(StringUtils.isBlank(expression)){
			submit(new SpiderTask(node, input, executor), context, page);
			return true;
		}
		try {
			Object source = ExpressionUtils.execute(expression, variables);
			if(source == null){
				return false;
			}
			Collection<?> collection = source instanceof Collection<?> values ? values : null;
			boolean array = source.getClass().isArray();
			int size = collection != null ? collection.size() : array ? Array.getLength(source) : NumberUtils.toInt(source.toString(), 0);
			int start = Math.max(NumberUtils.toInt(node.getStringJsonValue(LoopExecutor.LOOP_START), 0), 0);
			int end = LoopExecutor.endIndex(node, size, start, context);
			if(start >= end){
				return false;
			}
			Object[] items = LoopExecutor.selectedItems(source, start, end);
			String index = node.getStringJsonValue(ShapeExecutor.LOOP_VARIABLE_NAME);
			String item = node.getStringJsonValue(LoopExecutor.LOOP_ITEM, "item");
			// 游标持有一个待执行计数，避免汇合节点在下一条尚未创建时提前放行
			increment(node, page);
			Deque<BooleanSupplier> loops = page == null ? context.pendingLoops() : page.loops;
			loops.addFirst(new BooleanSupplier(){
				int next = start;

				@Override
				public boolean getAsBoolean(){
					int i = next++;
					Map<String, Object> row = new HashMap<>(input);
					if(StringUtils.isNotBlank(index)){
						row.put(index, i);
					}
					row.put(item, items == null ? i : items[i - start]);
					SpiderTask task = new SpiderTask(node, row, executor);
					task.row = i + 1;
					submit(task, context, page);
					if(next == end){
						decrement(node, page);
					}
					return next < end;
				}
			});
			return true;
		} catch (RuntimeException error) {
			tracePreparationFailure(node, context, variables, error);
			throw new IllegalStateException("获取循环数据失败：" + node.getNodeName(), error);
		}
	}

	private void increment(SpiderNode node, LocalExecution page){
		if(page == null){
			node.increment();
		}else{
			page.pending.merge(node, 1, Integer::sum);
		}
	}

	private void decrement(SpiderNode node, LocalExecution page){
		if(page == null){
			node.decrement();
		}else{
			page.pending.compute(node, (key, count) -> count == 1 ? null : count - 1);
		}
	}

	private void submit(SpiderTask task, SpiderContext context, LocalExecution page){
		increment(task.node, page);
		task.runnable = TtlRunnable.get(() -> runTask(task, context));
		if(page != null){
			page.tasks.addLast(task);
		}else if(task.executor.isThread()){
			context.getFutureQueue().add(context.getThreadPool().submitAsync(task.runnable, task, task.node));
		}else{
			FutureTask<SpiderTask> future = new FutureTask<>(task.runnable, task);
			future.run();
			context.getFutureQueue().add(future);
		}
	}

	private void fail(SpiderContext context, SpiderNode node, Throwable error) {
		if(context.getFailure() == null){
			context.setFailure(new IllegalStateException("节点「" + node.getNodeName() + "」执行失败：" + error.getMessage(), error));
		}
		context.setRunning(false);
		context.stop();
	}

	private void runTask(SpiderTask task, SpiderContext context) {
		if(!context.isRunning() || !context.control().awaitReady()){
			return;
		}
		SpiderNode node = task.node;
		AtomicInteger count = context.get(ATOMIC_DEAD_CYCLE);
		if(count != null && count.incrementAndGet() > deadCycle){
			fail(context, node, new IllegalStateException("超过测试节点执行上限"));
			return;
		}

		SpiderNode root = context.getRootNode();
		String policy = node.getStringJsonValue("failurePolicy", "inherit");
		if("inherit".equals(policy)){
			policy = root.getStringJsonValue("failurePolicy", "flow");
		}
		// 容器节点的下游可能已产生写入，只在实际失败的节点进行重试
		String shape = node.getStringJsonValue("shape");
		if("pagination".equals(shape) || "process".equals(shape) || "control".equals(shape)
				|| "loop".equals(shape) && LoopExecutor.serial(node)){
			policy = "flow";
		}
		boolean interactive = "pause".equals(policy) || "retryPause".equals(policy);
		int retries = "retryPause".equals(policy) ? Math.max(0, NumberUtils.toInt(root.getStringJsonValue("failureRetries"), 3)) : 0;
		// 请求节点配置了独立重试时沿用其条件和间隔，耗尽后直接进入人工处理
		if("request".equals(shape) && NumberUtils.toInt(node.getStringJsonValue("retryCount"), 0) > 0){
			retries = 0;
		}
		int delay = Math.max(0, NumberUtils.toInt(root.getStringJsonValue("failureDelay"), 5000));
		Map<String, Object> input = interactive ? new HashMap<>(task.variables) : null;
		LocalExecution scope = LOCAL_EXECUTION.get();
		Integer row = task.row;
		Object page = null;
		for(LocalExecution current = scope; current != null; current = current.parent){
			if(page == null){ page = current.pageNumber; }
			if(row == null){ row = current.row; }
		}
		for(int attempt = 1; context.isRunning(); attempt++){
			try {
				executeTask(node, context, task.variables, task.executor);
				return;
			} catch (Throwable error) {
				logger.error("节点[{}:{}]执行失败，页码={}，记录={}，第{}次尝试", node.getNodeName(), node.getNodeId(), page, row, attempt, error);
				if(!context.isRunning() || "flow".equals(policy)){
					return;
				}
				if(!(error instanceof Exception) || "fail".equals(policy)){
					fail(context, node, error);
					return;
				}
				String action = policy;
				if(attempt <= retries){
					logger.warn("节点[{}]将在 {} ms 后重试", node.getNodeName(), delay);
					if(!context.control().awaitRetry(delay)){ return; }
					action = "retry";
				}else if(interactive && context.supportsInteraction()){
					logger.warn("任务异常暂停，等待处理节点[{}:{}]", node.getNodeName(), node.getNodeId());
					action = context.control().awaitDecision(node, error, page, row, attempt);
				}
				if("stop".equals(action)){ return; }
				if("skip".equals(action)){
					logger.warn("跳过当前记录，节点[{}:{}]，页码={}，记录={}", node.getNodeName(), node.getNodeId(), page, row);
					task.skipped = true;
					if(findScope("loop") != null){
						control(context, "continue", "跳过失败记录");
					}
					return;
				}
				if(!"retry".equals(action)){
					fail(context, node, error);
					return;
				}
				// 等待其他并行节点的异常处置完成后再执行重试
				if(!context.control().awaitReady()){
					return;
				}
				logger.info("重试节点[{}:{}]，页码={}，记录={}", node.getNodeName(), node.getNodeId(), page, row);
				task.variables.clear();
				task.variables.putAll(input);
			}
		}
	}

	private void tracePreparationFailure(SpiderNode node, SpiderContext context, Map<String, Object> variables, Throwable failure) {
		BiConsumer<Map<String, Object>, Throwable> trace = context.beginNodeTrace(node, variables);
		if(trace != null){
			trace.accept(variables, failure);
		}
	}

	private void executeTask(SpiderNode node, SpiderContext context, Map<String, Object> variables, ShapeExecutor executor) {
		BiConsumer<Map<String, Object>, Throwable> trace = context.beginNodeTrace(node, variables);
		Throwable failure = null;
		try {
			executor.execute(node, context, variables);
			variables.remove("ex");
		} catch (Throwable t) {
			failure = t;
			variables.put("ex", t);
			throw t;
		} finally {
			if(trace != null){
				trace.accept(variables, failure);
			}
		}
	}

	/**
	 *	判断箭头上的表达式是否成立
	 */
	private boolean executeCondition(SpiderNode fromNode, SpiderNode node, Map<String, Object> variables, SpiderContext context) {
		if(fromNode == null){
			return true;
		}
		boolean hasException = variables.get("ex") != null;
		String exceptionFlow = node.getExceptionFlow(fromNode.getNodeId());
		String condition = node.getCondition(fromNode.getNodeId());
		if(("1".equalsIgnoreCase(exceptionFlow) && !hasException) || ("2".equalsIgnoreCase(exceptionFlow) && hasException)){
			context.traceEdge(fromNode, node, condition, "exception-flow", null);
			return false;
		}
		// 异常记录只有明确选用异常分支才允许写库，避免默认连线写入不完整的数据
		if(hasException && "output".equals(node.getStringJsonValue("shape"))
				&& "1".equals(node.getStringJsonValue("output-database")) && !"1".equals(exceptionFlow)){
			context.traceEdge(fromNode, node, condition, "exception-flow", null);
			return false;
		}
		String description = condition;
		String shape = fromNode.getStringJsonValue("shape");
		// 逐条循环的普通出线是循环体，迭代失败时仅分派循环自身的异常处理，防止重复执行
		if(hasException && "loop".equals(shape) && LoopExecutor.serial(fromNode) && !"1".equals(exceptionFlow)){
			context.traceEdge(fromNode, node, condition, "exception-flow", null);
			return false;
		}
		if("branch".equals(shape) && !"1".equals(exceptionFlow)){
			String route = node.getRoute(fromNode.getNodeId());
			List<?> matched = hasException ? Collections.emptyList() : (List<?>) variables.get("branchResult");
			boolean selected = route.isEmpty() ? matched.isEmpty() : matched.contains(route);
			description = route.isEmpty() ? "默认分支" : route;
			if(!selected){
				context.traceEdge(fromNode, node, description, "not-matched", null);
				return false;
			}
			// 同一条连线只记录一次最终结果
			if(StringUtils.isNotBlank(condition)){
				description += " · " + condition;
			}
		}
		if(StringUtils.isBlank(condition)){
			context.traceEdge(fromNode, node, description, "matched", null);
			return true;
		}
		try {
			Object result = ExpressionUtils.execute(condition, variables);
			boolean matched = "true".equals(result) || Boolean.TRUE.equals(result);
			context.traceEdge(fromNode, node, description, matched ? "matched" : "not-matched", null);
			logger.debug("判断{}={}", condition, matched);
			return matched;
		} catch (Exception e) {
			context.traceEdge(fromNode, node, description, "error", e);
			// 上游失败时，依赖成功结果的条件可能无法计算，继续检查其余异常连线
			if(!hasException){
				throw new IllegalStateException("判断连线条件失败：" + condition, e);
			}
			logger.error("判断{}出错,异常信息：{}", condition, e);
			return false;
		}
	}

	private static class LocalExecution {
		final LocalExecution parent = LOCAL_EXECUTION.get();
		final SpiderNode entry;
		PagePolicy policy;
		Integer row;
		Object pageNumber;
		boolean stopped;
		boolean continueLoop;
		boolean finishPage;
		final Deque<BooleanSupplier> loops = new ArrayDeque<>();
		final Deque<SpiderTask> tasks = new ArrayDeque<>();
		final Map<SpiderNode, Integer> pending = new IdentityHashMap<>();
		final Map<SpiderNode, Map<String, Object>> joinCache = new LinkedHashMap<>();
		boolean started;
		Boolean hasNext;

		LocalExecution(SpiderNode entry) {
			this.entry = entry;
		}
	}

	class SpiderTask{

		Runnable runnable;
		Integer row;
		boolean skipped;

		SpiderNode node;

		Map<String,Object> variables;

		ShapeExecutor executor;

		public SpiderTask(SpiderNode node, Map<String, Object> variables,ShapeExecutor executor) {
			this.node = node;
			this.variables = variables;
			this.executor = executor;
		}
	}
}
