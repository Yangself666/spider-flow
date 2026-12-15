package org.spiderflow.core.executor.shape;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONPath;
import org.apache.commons.lang3.StringUtils;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.core.utils.XPathSelector;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.io.SpiderResponse;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class ExtractExecutor implements ShapeExecutor {

	private static final String[] FIELDS = {"resultName", "method", "rule", "quantity", "readAs", "attribute",
			"group", "trimText", "required", "fallback", "onError"};

	@Override
	public String supportShape() {
		return "extract";
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		String expression = node.getStringJsonValue("source", "${resp}");
		if("{{=d.data.object.source || '${resp}'}}".equals(expression)){
			expression = "${resp}";
		}
		Object input = ExpressionUtils.execute(expression, variables);
		if(input instanceof SpiderResponse response){
			input = response.getHtml();
		}
		// 全部规则完成后统一写入，避免失败时下游读到半组变量
		variables.putAll(extract(node, input));
	}

	public Map<String, Object> extract(SpiderNode node, Object input) {
		if(input == null){
			throw new IllegalArgumentException("提取输入为空");
		}
		List<Map<String, String>> rules;
		if("multi".equals(node.getStringJsonValue("extractMode"))){
			rules = node.getListJsonValue(FIELDS);
		}else{
			// 旧版流程将单条规则直接存为节点属性
			Map<String, String> legacy = new HashMap<>();
			for(String field : FIELDS){
				legacy.put(field, node.getStringJsonValue(field));
			}
			legacy.put("resultName", node.getStringJsonValue("resultName", "items"));
			rules = List.of(legacy);
		}
		if(rules.isEmpty()){
			throw new IllegalArgumentException("请至少添加一条提取规则");
		}
		Source source = new Source(input);
		Map<String, Object> outputs = new LinkedHashMap<>();
		int index = 0;
		for(Map<String, String> field : rules){
			String name = StringUtils.trimToEmpty(field.get("resultName"));
			try {
				index++;
				NodeValues.outputName(name);
				if(outputs.containsKey(name)){
					throw new IllegalArgumentException("输出变量重复");
				}
				if(StringUtils.isBlank(field.get("rule"))){
					throw new IllegalArgumentException("请填写提取规则");
				}
				outputs.put(name, extractField(source, field));
			} catch (RuntimeException e) {
				throw new IllegalArgumentException("第 " + index + " 条规则「" + name + "」：" + e.getMessage(), e);
			}
		}
		return outputs;
	}

	private Object extractField(Source source, Map<String, String> field) {
		boolean all = !"first".equals(field.get("quantity"));
		List<Object> matches;
		try {
			matches = match(source, field, all);
		} catch (RuntimeException e) {
			if(!"fallback".equals(field.get("onError"))){
				throw e;
			}
			matches = new ArrayList<>();
		}
		if("1".equals(field.get("trimText"))){
			matches.replaceAll(value -> value instanceof String text ? text.strip() : value);
		}
		if(matches.stream().allMatch(NodeValues::empty)){
			String fallback = field.get("fallback");
			if(StringUtils.isNotBlank(fallback)){
				matches = List.of(fallback);
			}else if("1".equals(field.get("required"))){
				throw new IllegalArgumentException("必填字段为空");
			}
		}
		return all ? matches : matches.isEmpty() ? null : matches.get(0);
	}

	private List<Object> match(Source source, Map<String, String> field, boolean all) {
		String rule = field.get("rule");
		List<Object> matches = new ArrayList<>();
		switch(StringUtils.defaultIfBlank(field.get("method"), "css")){
			case "json" -> {
				Object value = JSONPath.eval(source.json(), rule);
				if(value instanceof Collection<?> list){
					if(all){
						matches.addAll(list);
					}else if(!list.isEmpty()){
						matches.add(list.iterator().next());
					}
				}else if(value != null){
					matches.add(value);
				}
			}
			case "regex" -> {
				int group = Integer.parseInt(StringUtils.defaultIfBlank(field.get("group"), "0"));
				Matcher matcher = Pattern.compile(rule).matcher(source.input.toString());
				if(group < 0 || group > matcher.groupCount()){
					throw new IllegalArgumentException("正则分组超出范围");
				}
				while(matcher.find()){
					matches.add(matcher.group(group));
					if(!all){
						break;
					}
				}
			}
			case "css", "xpath" -> {
				Element root = source.html();
				List<? extends Node> nodes = "xpath".equals(field.get("method"))
						? source.xpath().select(rule, !all) : root.select(rule);
				for(Node match : nodes){
					if(match instanceof Element element){
						matches.add(switch(StringUtils.defaultIfBlank(field.get("readAs"), "text")){
							case "html" -> element.html();
							case "outer" -> element.outerHtml();
							case "attr" -> element.attr(StringUtils.defaultIfBlank(field.get("attribute"), "href"));
							default -> element.text();
						});
					}else if(match instanceof TextNode text){
						matches.add(text.getWholeText());
					}
					if(!all && !matches.isEmpty()){
						break;
					}
				}
			}
			default -> throw new IllegalArgumentException("未知提取方式");
		}
		return matches;
	}

	// 缓存仅在本次节点执行中有效，CSS 与 XPath 共享同一棵 DOM 树
	private static final class Source {
		private final Object input;
		private Element html;
		private XPathSelector selector;
		private Object json;
		private boolean parsed;

		Source(Object input) {
			this.input = input;
		}

		Element html() {
			if(html == null){
				html = input instanceof Element element ? element : Jsoup.parse(input.toString());
			}
			return html;
		}

		XPathSelector xpath() {
			if(selector == null){
				selector = new XPathSelector(html());
			}
			return selector;
		}

		Object json() {
			if(!parsed){
				json = input instanceof String text ? JSON.parse(text) : input;
				parsed = true;
			}
			return json;
		}
	}
}
