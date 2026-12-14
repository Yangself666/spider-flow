package org.spiderflow.core.executor.shape;

import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.Spider;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;

@Component
public class ControlExecutor implements ShapeExecutor {

	@Override
	public String supportShape() {
		return "control";
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		String reason = node.getStringJsonValue("reason");
		Spider.control(context, node.getStringJsonValue("action", "branch"),
				reason == null ? "" : Objects.toString(ExpressionUtils.execute(reason, variables), ""));
	}

	@Override
	public boolean allowExecuteNext(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		return false;
	}
}
