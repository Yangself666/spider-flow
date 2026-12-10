package org.spiderflow.core.executor.shape;

import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.Spider;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.util.Map;

@Component
public class PageDecisionExecutor implements ShapeExecutor {

	@Override
	public String supportShape() {
		return "pageDecision";
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		if("fail".equals(node.getStringJsonValue("pageDecisionMode"))){
			Object reason = ExpressionUtils.execute(node.getStringJsonValue("pageFailureReason"), variables);
			throw new IllegalStateException(reason == null || reason.toString().isBlank() ? "当前页处理失败" : reason.toString());
		}
		Object result = ExpressionUtils.execute(node.getStringJsonValue("hasNextPage"), variables);
		if(result instanceof Boolean hasNext){
			Spider.setPageDecision(hasNext);
		}else{
			throw new IllegalArgumentException("继续翻页条件必须返回布尔值");
		}
	}
}
