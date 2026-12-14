package org.spiderflow.core.executor.shape;

import org.spiderflow.core.utils.ExpressionUtils;
import org.spiderflow.model.SpiderNode;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;

public final class PagePolicy {
	private final String mode;
	private final String source;
	private final String expression;
	private final int size;
	private Object cursor;

	PagePolicy(SpiderNode node, int size, int limit, Map<String, Object> variables) {
		this.size = size;
		mode = node.getStringJsonValue("stopMode", "manual");
		source = node.getStringJsonValue("checkNode", "");
		expression = node.getStringJsonValue("checkValue", "");
		if("count".equals(mode) && limit == 0){
			throw new IllegalArgumentException("固定页数需要设置最多处理页数");
		}
		if(automatic() && (source.isBlank() || expression.isBlank())){
			throw new IllegalArgumentException("请选择判定位置并填写判定值");
		}
		if("cursor".equals(mode)){
			cursor = ExpressionUtils.execute(node.getStringJsonValue("initialCursor", ""), variables);
		}
	}

	public boolean automatic() {
		return !"manual".equals(mode) && !"count".equals(mode);
	}

	void prepare(Map<String, Object> variables) {
		if("cursor".equals(mode)){
			variables.put("pageCursor", cursor);
		}
	}

	public boolean observes(SpiderNode node) {
		return automatic() && source.equals(node.getNodeId());
	}

	public boolean hasNext(Map<String, Object> variables) {
		Object value = ExpressionUtils.execute(expression, variables);
		return switch(mode){
			case "present" -> !NodeValues.empty(value);
			case "full", "list" -> {
				int count;
				if(value instanceof Collection<?> rows){
					count = rows.size();
				}else if(value != null && value.getClass().isArray()){
					count = Array.getLength(value);
				}else{
					throw new IllegalArgumentException("分页判定值需要为列表或数组");
				}
				yield count >= ("full".equals(mode) ? size : 1);
			}
			case "boolean" -> {
				if(!(value instanceof Boolean flag)){
					throw new IllegalArgumentException("分页条件必须返回布尔值");
				}
				yield flag;
			}
			case "cursor" -> {
				boolean changed = !NodeValues.empty(value) && !Objects.equals(cursor, value);
				cursor = value;
				yield changed;
			}
			default -> throw new IllegalArgumentException("未知分页判定方式：" + mode);
		};
	}
}
