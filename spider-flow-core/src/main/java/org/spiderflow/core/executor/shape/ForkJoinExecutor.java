package org.spiderflow.core.executor.shape;

import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.Spider;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 等待执行结束执行器
 * 
 */
@Component
public class ForkJoinExecutor implements ShapeExecutor {

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
	}

	@Override
	public String supportShape() {
		return "forkJoin";
	}

	@Override
	public boolean allowExecuteNext(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		// 到达时只登记变量，调度器在每条分支结束后统一检查是否可以放行
		Spider.deferJoin(context, node, variables);
		return false;
	}
}
