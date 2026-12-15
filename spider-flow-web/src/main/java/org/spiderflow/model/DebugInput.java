package org.spiderflow.model;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.jsoup.nodes.Node;
import org.jsoup.select.Elements;
import org.spiderflow.core.io.HttpResponse;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

/** 每次采样和重放各复制一次，保留同一输入中的引用关系 */
public final class DebugInput {

	private final IdentityHashMap<Object, Object> copies = new IdentityHashMap<>();
	private long remaining = 16 * 1024 * 1024;

	private DebugInput() {
	}

	@SuppressWarnings("unchecked")
	public static Map<String, Object> copy(Map<String, Object> input){
		return (Map<String, Object>) new DebugInput().value(input, 0);
	}

	// 按内容大小估算占用，在分配大数组前检查上限
	private void reserve(long bytes){
		remaining -= bytes;
		if(remaining < 0){
			throw new IllegalArgumentException("节点输入快照超过 16 MiB，请缩小样本或减少上游传入变量");
		}
	}

	@SuppressWarnings("unchecked")
	private Object value(Object input, int depth){
		if(input == null || input instanceof Boolean || input instanceof Character || input instanceof Enum<?>
				|| input instanceof Byte || input instanceof Short || input instanceof Integer || input instanceof Long
				|| input instanceof Double || input instanceof Float || input instanceof BigInteger || input instanceof BigDecimal
				|| !input.getClass().isArray() && input.getClass().getPackageName().equals("java.time") || input instanceof UUID){
			return input;
		}
		if(copies.containsKey(input)){
			return copies.get(input);
		}
		if(depth > 64){
			throw new IllegalArgumentException("节点输入快照嵌套超过 64 层");
		}
		reserve(64);
		Object result;
		if(input instanceof String text){
			reserve(2L * text.length());
			result = text;
		}else if(input instanceof Date date){
			result = date.clone();
		}else if(input instanceof HttpResponse response){
			reserve(response.getBytes().length);
			result = response.detached();
		}else if(input instanceof Node node){
			reserve(4L * node.outerHtml().length());
			result = node.clone();
		}else if(input instanceof Map<?, ?> map){
			reserve(48L * map.size());
			Map<Object, Object> target = input instanceof JSONObject ? (Map<Object, Object>)(Map<?, ?>)new JSONObject() : new LinkedHashMap<>();
			copies.put(input, target);
			for(var entry : map.entrySet()){
				target.put(value(entry.getKey(), depth + 1), value(entry.getValue(), depth + 1));
			}
			return target;
		}else if(input instanceof Collection<?> collection){
			reserve((input instanceof Set ? 48L : 8L) * collection.size());
			Collection<Object> target = newCollection(collection);
			copies.put(input, target);
			for(Object item : collection){
				target.add(value(item, depth + 1));
			}
			return target;
		}else if(input.getClass().isArray()){
			int size = Array.getLength(input);
			Class<?> type = input.getClass().getComponentType();
			reserve((type == byte.class ? 1L : 8L) * size);
			result = Array.newInstance(type, size);
			copies.put(input, result);
			if(type.isPrimitive()){
				System.arraycopy(input, 0, result, 0, size);
			}else{
				for(int i = 0; i < size; i++){
					Array.set(result, i, value(Array.get(input, i), depth + 1));
				}
			}
		}else{
			throw new IllegalArgumentException("节点输入包含无法复用的类型：" + input.getClass().getSimpleName());
		}
		copies.put(input, result);
		return result;
	}

	@SuppressWarnings("unchecked")
	private Collection<Object> newCollection(Collection<?> source){
		if(source instanceof Elements){
			return (Collection<Object>)(Collection<?>)new Elements();
		}
		if(source instanceof JSONArray){
			return new JSONArray();
		}
		return source instanceof Set ? new LinkedHashSet<>() : new ArrayList<>(source.size());
	}
}
