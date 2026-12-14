package org.spiderflow.core.executor.shape;

import org.apache.commons.lang3.StringUtils;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.util.*;

@Component
public class TransformExecutor implements ShapeExecutor {

	@Override
	public String supportShape() {
		return "transform";
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		Object result = transform(node, variables);
		variables.put(node.getStringJsonValue("resultName", "result").trim(), result);
		if(context.isDebug()){
			context.pause(node.getNodeId(), "transform-result", "result", result);
		}
	}

	public Object transform(SpiderNode node, Map<String, Object> variables) {
		List<Map<String, String>> fields = node.getListJsonValue(
				"field-source", "field-target", "field-type", "field-default", "field-required");
		String source = node.getStringJsonValue("source");
		// 兼容旧编辑器写入的未展开模板
		if("{{=d.data.object.source || '${rows}'}}".equals(source)){
			source = "${rows}";
		}
		if(StringUtils.isBlank(source)){
			throw new IllegalArgumentException("请填写输入表达式");
		}
		Object input = ExpressionUtils.execute(source, variables);
		if(input instanceof Map<?, ?> row){
			return mapRow(row, fields);
		}
		Iterable<?> rows;
		if(input instanceof Iterable<?> iterable){
			rows = iterable;
		}else if(input != null && input.getClass().isArray()){
			List<Object> array = new ArrayList<>(Array.getLength(input));
			for(int i = 0; i < Array.getLength(input); i++){
				array.add(Array.get(input, i));
			}
			rows = array;
		}else{
			throw new IllegalArgumentException("输入应为对象或对象列表");
		}

		List<Map<?, ?>> result = new ArrayList<>();
		String filter = node.getStringJsonValue("filter");
		String sortField = StringUtils.trimToEmpty(node.getStringJsonValue("sortField"));
		String[] uniqueFields = StringUtils.split(node.getStringJsonValue("uniqueFields"), ',');
		Set<List<Object>> seen = new HashSet<>();
		int rowNumber = 0;
		for(Object value : rows){
			rowNumber++;
			try {
				if(!(value instanceof Map<?, ?> row)){
					throw new IllegalArgumentException("输入项应为对象");
				}
				if(!matches(row, filter, variables)){
					continue;
				}
				Map<?, ?> mapped = mapRow(row, fields);
				// 按输出字段去重，保留输入顺序中首次出现的记录
				if(uniqueFields == null || seen.add(uniqueKey(mapped, uniqueFields))){
					result.add(mapped);
				}
			} catch (RuntimeException e) {
				throw new IllegalArgumentException("第 " + rowNumber + " 条记录：" + e.getMessage(), e);
			}
		}
		if(StringUtils.isNotBlank(sortField)){
			sort(result, sortField, "desc".equals(node.getStringJsonValue("sortOrder")));
		}
		return result;
	}

	private boolean matches(Map<?, ?> row, String filter, Map<String, Object> variables) {
		if(StringUtils.isBlank(filter)){
			return true;
		}
		Map<String, Object> scope = new HashMap<>(variables);
		scope.put("item", row);
		Object result = ExpressionUtils.execute(filter, scope);
		if(result instanceof Boolean matches){
			return matches;
		}
		throw new IllegalArgumentException("筛选条件需要返回布尔值");
	}

	private Map<?, ?> mapRow(Map<?, ?> row, List<Map<String, String>> fields) {
		if(fields.isEmpty()){
			return new LinkedHashMap<>(row);
		}
		Map<String, Object> result = new LinkedHashMap<>();
		for(Map<String, String> field : fields){
			String source = StringUtils.trimToEmpty(field.get("field-source"));
			String target = StringUtils.defaultIfBlank(StringUtils.trim(field.get("field-target")), source);
			if(source.isEmpty()){
				throw new IllegalArgumentException("请输入来源字段");
			}
			if(result.containsKey(target)){
				throw new IllegalArgumentException("输出字段重复：" + target);
			}
			Object value = row.get(source);
			if(isEmpty(value)){
				value = StringUtils.defaultIfBlank(field.get("field-default"), value == null ? null : value.toString());
			}
			if("1".equals(field.get("field-required")) && isEmpty(value)){
				throw new IllegalArgumentException("必填字段为空：" + source);
			}
			try {
				result.put(target, isEmpty(value) ? value : convert(value, field.get("field-type")));
			} catch (IllegalArgumentException e) {
				throw new IllegalArgumentException("字段「" + source + "」" + e.getMessage(), e);
			}
		}
		return result;
	}

	private boolean isEmpty(Object value) {
		return value == null || value instanceof String text && StringUtils.isBlank(text);
	}

	private Object convert(Object value, String type) {
		return switch (StringUtils.defaultIfBlank(type, "original")) {
			case "original" -> value;
			case "string" -> value.toString();
			case "number" -> {
				try {
					yield new BigDecimal(value.toString().trim());
				} catch (NumberFormatException e) {
					throw new IllegalArgumentException("无法转换为数字", e);
				}
			}
			case "boolean" -> switch (value.toString().trim().toLowerCase(Locale.ROOT)) {
				case "true", "1" -> true;
				case "false", "0" -> false;
				default -> throw new IllegalArgumentException("无法转换为布尔值");
			};
			default -> throw new IllegalArgumentException("使用了未知的转换类型：" + type);
		};
	}

	private List<Object> uniqueKey(Map<?, ?> row, String[] fields) {
		List<Object> key = new ArrayList<>(fields.length);
		for(String field : fields){
			Object value = fieldValue(row, field.trim());
			key.add(value instanceof BigDecimal number ? number.stripTrailingZeros() : value);
		}
		return key;
	}

	private void sort(List<Map<?, ?>> rows, String field, boolean descending) {
		boolean numeric = rows.stream().map(row -> fieldValue(row, field)).filter(Objects::nonNull)
				.allMatch(Number.class::isInstance);
		Comparator<Object> order = numeric
				? Comparator.comparing(value -> new BigDecimal(value.toString()))
				: Comparator.comparing(Object::toString);
		if(descending){
			order = order.reversed();
		}
		rows.sort(Comparator.comparing(row -> fieldValue(row, field), Comparator.nullsLast(order)));
	}

	private Object fieldValue(Map<?, ?> row, String field) {
		if(!row.containsKey(field)){
			throw new IllegalArgumentException("输出中找不到字段：" + field);
		}
		return row.get(field);
	}
}
