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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;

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
		//将上下文存到ThreadLocal里，以便后续使用
		SpiderContextHolder.set(context);
		//死循环检测的计数器（死循环检测只在测试时有效）
		AtomicInteger executeCount = new AtomicInteger(0);
		//存入到上下文中，以供后续检测
		context.put(ATOMIC_DEAD_CYCLE, executeCount);
		//执行根节点
		try {
			executeRoot(root, context, new HashMap<>());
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
		//创建子线程池，采用一父多子的线程池,子线程数不能超过总线程数（超过时进入队列等待）,+1是因为会占用一个线程用来调度执行下一级
		SubThreadPoolExecutor pool = executorInstance.createSubThreadPoolExecutor(Math.max(nThreads,1) + 1,submitStrategy);
		context.setRootNode(root);
		context.setThreadPool(pool);
		//触发监听器
		if (listeners != null) {
			listeners.forEach(listener -> listener.beforeStart(context));
		}
		Comparator<SpiderNode> comparator = submitStrategy.comparator();
		//启动一个线程开始执行任务,并监听其结束并执行下一级
		Future<?> f = pool.submitAsync(TtlRunnable.get(() -> {
			try {
				//执行具体节点
				Spider.this.executeNode(null, root, context, variables);
				Queue<Future<?>> queue = context.getFutureQueue();
				//循环从队列中获取Future,直到队列为空结束,当任务完成时，则执行下一级
				while (!queue.isEmpty()) {
					try {
						context.control().awaitReady();
						//TODO 这里应该是取出最先执行完毕的任务
						Optional<Future<?>> max = queue.stream().filter(Future::isDone).max((o1, o2) -> {
							try {
								return comparator.compare(((SpiderTask) o1.get()).node, ((SpiderTask) o2.get()).node);
							} catch (InterruptedException | ExecutionException e) {
							}
							return 0;

						});
						if (max.isPresent()) {	//判断任务是否完成
							queue.remove(max.get());
							if (context.isRunning()) {	//检测是否运行中(当在页面中点击"停止"时,此值为false,其余为true)
								SpiderTask task = (SpiderTask) max.get().get();
								task.node.decrement();	//任务执行完毕,计数器减一(该计数器是给Join节点使用)
								if(task.skipped){
									continue;
								}
								if (task.variables.get("ex") instanceof Throwable || task.executor.allowExecuteNext(task.node, context, task.variables)) {	//判断是否允许执行下一级
									logger.debug("执行节点[{}:{}]完毕", task.node.getNodeName(), task.node.getNodeId());
									//执行下一级
									boolean scheduled = Spider.this.executeNextNodes(task.node, context, task.variables);
									if(!scheduled && task.variables.get("ex") instanceof Throwable error){
										fail(context, task.node, error);
									}
								} else {
									logger.debug("执行节点[{}:{}]完毕，忽略执行下一节点", task.node.getNodeName(), task.node.getNodeId());
								}
							}
						}
						//睡眠1ms,让出cpu
						Thread.sleep(1);
					} catch (InterruptedException ignored) {
					} catch (Throwable t){
						logger.error("流程调度失败",t);
						fail(context, root, t);
					}
				}
				//等待线程池结束
				pool.awaitTermination();
			} finally {
				//触发监听器
				if (listeners != null) {
					listeners.forEach(listener -> listener.afterEnd(context));
				}
			}
		}), null, root);
		try {
			f.get();	//阻塞等待所有任务执行完毕
			if(context.getFailure() != null){
				throw context.getFailure();
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			context.setRunning(false);
			context.stop();
			throw new IllegalStateException("任务等待被中断", e);
		} catch (ExecutionException e) {
			throw new IllegalStateException("任务调度失败", e.getCause());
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
			while(context.isRunning() && !scope.stopped && !scope.tasks.isEmpty()){
				SpiderTask task = scope.tasks.removeFirst();
				task.runnable.run();
				scope.pending.compute(task.node, (key, count) -> count == 1 ? null : count - 1);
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
					int before = scope.tasks.size();
					executeNextNodes(task.node, context, task.variables);
					if(scope.tasks.size() == before && firstFailure == null){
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

	public static Map<String, Map<String, Object>> pageJoinCache() {
		LocalExecution page = LOCAL_EXECUTION.get();
		return page == null ? null : page.joinCache;
	}

	public static boolean isNodeDone(SpiderNode node) {
		LocalExecution page = LOCAL_EXECUTION.get();
		return page == null ? node.isDone() : node.isDone(page.pending::containsKey);
	}

	/**
	 * 执行下一级节点
	 */
	private boolean executeNextNodes(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		boolean scheduled = false;
		List<SpiderNode> nextNodes = node.getNextNodes();
		if (nextNodes != null) {
			for (SpiderNode nextNode : nextNodes) {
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
		int loopCount = 1;	//循环次数默认为1,如果节点有循环属性且填了循环次数/集合,则取出循环次数
		int loopStart = 0;	//循环起始位置
		int loopEnd = 1;	//循环结束位置
		String loopCountStr = executor instanceof LoopExecutor && LoopExecutor.serial(node)
				? null : node.getStringJsonValue(ShapeExecutor.LOOP_COUNT);
		Object loopArray = null;
		boolean isLoop = false;
		if (isLoop = StringUtils.isNotBlank(loopCountStr)) {
			try {
				loopArray = ExpressionUtils.execute(loopCountStr, variables);
				if(loopArray == null){
					loopCount = 0;
				}else if(loopArray instanceof Collection){
					loopCount = ((Collection)loopArray).size();
					loopArray = ((Collection)loopArray).toArray();
				}else if(loopArray.getClass().isArray()){
					loopCount = Array.getLength(loopArray);
				}else{
					loopCount = NumberUtils.toInt(loopArray.toString(),0);
					loopArray = null;
				}
				loopEnd = loopCount;
				if(loopCount > 0){
					loopStart = Math.max(NumberUtils.toInt(node.getStringJsonValue(LoopExecutor.LOOP_START), 0),0);
					int end = NumberUtils.toInt(node.getStringJsonValue(LoopExecutor.LOOP_END), -1);
					if(end >=0){
						loopEnd = Math.min(end,loopEnd);
					}else{
						loopEnd = Math.max(loopEnd + end + 1,0);
					}
				}
				logger.info("获取循环次数{}={}", loopCountStr, loopCount);
			} catch (Throwable t) {
				tracePreparationFailure(node, context, variables, t);
				if(page != null){
					throw new IllegalStateException("获取循环次数失败", t);
				}
				fail(context, node, t);
				return false;
			}
		}
		if (loopCount > 0) {
			//获取循环下标的变量名称
			String loopVariableName = node.getStringJsonValue(ShapeExecutor.LOOP_VARIABLE_NAME);
			String loopItem = node.getStringJsonValue(LoopExecutor.LOOP_ITEM,"item");
			List<SpiderTask> tasks = new ArrayList<>();
			for (int i = loopStart; i < loopEnd; i++) {
				if (context.isRunning()) {
					if(page == null){
						node.increment();
					}else{
						page.pending.merge(node, 1, Integer::sum);
					}
					Map<String, Object> nVariables = new HashMap<>();
					// 判断是否需要传递变量
					if(fromNode == null || node.isTransmitVariable(fromNode.getNodeId())){
						nVariables.putAll(variables);
					}
					if(isLoop){
						// 存入下标变量
						if (!StringUtils.isBlank(loopVariableName)) {
							nVariables.put(loopVariableName, i);
						}
						// 存入item
						nVariables.put(loopItem,loopArray == null ? i : Array.get(loopArray, i));
					}
					SpiderTask task = new SpiderTask(node, nVariables, executor);
					task.row = isLoop ? i + 1 : null;
					task.runnable = TtlRunnable.get(() -> runTask(task, context));
					tasks.add(task);
				}
			}
			if(page != null){
				page.tasks.addAll(tasks);
				return !tasks.isEmpty();
			}
			LinkedBlockingQueue<Future<?>> futureQueue = context.getFutureQueue();
			for (SpiderTask task : tasks) {
				if(executor.isThread()){	//判断节点是否是异步运行
					//提交任务至线程池中,并将Future添加到队列末尾
					futureQueue.add(context.getThreadPool().submitAsync(task.runnable, task, node));
				}else{
					FutureTask<SpiderTask> futureTask = new FutureTask<>(task.runnable, task);
					futureTask.run();
					futureQueue.add(futureTask);
				}
			}
			return !tasks.isEmpty();
		}
		return false;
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
			if(!hasException && LOCAL_EXECUTION.get() != null){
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
		final Deque<SpiderTask> tasks = new ArrayDeque<>();
		final Map<SpiderNode, Integer> pending = new IdentityHashMap<>();
		final Map<String, Map<String, Object>> joinCache = new HashMap<>();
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
