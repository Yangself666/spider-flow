package org.spiderflow.core.executor.shape;

import org.apache.commons.lang3.math.NumberUtils;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.Spider;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.lang.reflect.Array;
import java.util.*;

@Component
public class LoopExecutor implements ShapeExecutor {

	public static final String LOOP_ITEM = "loopItem";
	public static final String LOOP_START = "loopStart";
	public static final String LOOP_END = "loopEnd";

	private final Spider spider;

	public LoopExecutor(Spider spider) {
		this.spider = spider;
	}

	public static boolean serial(SpiderNode node) {
		return "serial".equals(node.getStringJsonValue("loopMode"));
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		if(!serial(node)){
			return;
		}
		// 逐条模式只在上一次迭代结束后创建下一条的变量和任务
		Object source = ExpressionUtils.execute(node.getStringJsonValue(LOOP_COUNT), variables);
		if(source == null){
			return;
		}
		Iterator<?> iterator = source instanceof Collection<?> values ? values.iterator() : null;
		boolean array = source.getClass().isArray();
		int size = source instanceof Collection<?> values ? values.size()
				: array ? Array.getLength(source) : Integer.parseInt(source.toString());
		int start = Math.max(0, NumberUtils.toInt(node.getStringJsonValue(LOOP_START), 0));
		int end = NumberUtils.toInt(node.getStringJsonValue(LOOP_END), -1);
		end = end < 0 ? size + end + 1 : Math.min(end, size);
		String index = node.getStringJsonValue(LOOP_VARIABLE_NAME, "");
		String item = node.getStringJsonValue(LOOP_ITEM, "item");
		for(int i = iterator == null ? start : 0; i < end && context.isRunning(); i++){
			Object value = iterator != null ? iterator.next() : array ? Array.get(source, i) : i;
			if(i < start){
				continue;
			}
			Map<String, Object> row = new HashMap<>(variables);
			// 迭代从新的执行范围开始，上游异常已在进入循环时处理
			row.remove("ex");
			if(!index.isBlank()){
				row.put(index, i);
			}
			row.put(item, value);
			if(!spider.executeIteration(node, context, row, i + 1)){
				break;
			}
		}
	}

	@Override
	public boolean allowExecuteNext(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		return !serial(node);
	}

	@Override
	public String supportShape() {
		return "loop";
	}
}
