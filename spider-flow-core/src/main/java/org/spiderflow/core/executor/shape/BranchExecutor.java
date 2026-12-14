package org.spiderflow.core.executor.shape;

import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.regex.Pattern;

@Component
public class BranchExecutor implements ShapeExecutor {

	@Override
	public String supportShape() {
		return "branch";
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		List<Map<String, String>> rules = node.getListJsonValue("route", "left", "operator", "right");
		// 同名规则归为一组，按首次出现顺序匹配，顺序与 XML 中的连线顺序无关
		Map<String, List<Map<String, String>>> groups = new LinkedHashMap<>();
		for(Map<String, String> rule : rules){
			String route = rule.get("route").trim();
			if(route.isEmpty() || rule.get("left").isBlank()){
				throw new IllegalArgumentException("请填写分支名和判断变量");
			}
			groups.computeIfAbsent(route, key -> new ArrayList<>()).add(rule);
		}
		if(groups.isEmpty()){
			throw new IllegalArgumentException("请至少添加一条分支规则");
		}
		List<String> result = new ArrayList<>();
		boolean any = "or".equals(node.getStringJsonValue("logic"));
		for(var group : groups.entrySet()){
			boolean matched = any ? group.getValue().stream().anyMatch(rule -> matches(rule, variables))
					: group.getValue().stream().allMatch(rule -> matches(rule, variables));
			if(matched){
				result.add(group.getKey());
				if(!"all".equals(node.getStringJsonValue("matchMode"))){
					break;
				}
			}
		}
		variables.put("branchResult", result);
	}

	private boolean matches(Map<String, String> rule, Map<String, Object> variables) {
		String source = rule.get("left").trim();
		Object left = ExpressionUtils.execute(source.startsWith("${") ? source : "${" + source + "}", variables);
		String op = rule.get("operator");
		if("empty".equals(op) || "present".equals(op)){
			return NodeValues.empty(left) == "empty".equals(op);
		}
		if("expression".equals(op)){
			if(left instanceof Boolean value){
				return value;
			}
			throw new IllegalArgumentException("自定义条件必须返回布尔值");
		}
		String right = rule.get("right");
		Object target = right.startsWith("${") ? ExpressionUtils.execute(right, variables) : right;
		if(left == null || target == null){
			return "eq".equals(op) && left == target || "ne".equals(op) && left != target;
		}
		String a = left.toString();
		String b = target.toString();
		return switch(op){
			case "eq" -> a.equals(b);
			case "ne" -> !a.equals(b);
			case "gt" -> new BigDecimal(a).compareTo(new BigDecimal(b)) > 0;
			case "lt" -> new BigDecimal(a).compareTo(new BigDecimal(b)) < 0;
			case "contains" -> a.contains(b);
			case "excludes" -> !a.contains(b);
			case "regex" -> Pattern.compile(b).matcher(a).find();
			default -> throw new IllegalArgumentException("未知判断方式：" + op);
		};
	}
}
