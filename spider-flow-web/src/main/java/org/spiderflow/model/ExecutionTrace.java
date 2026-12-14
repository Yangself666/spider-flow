package org.spiderflow.model;

import org.spiderflow.io.SpiderResponse;

import java.lang.reflect.Array;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class ExecutionTrace {

	private static final int EVENT_LIMIT = 1000;
	private static final int VALUE_LIMIT = 60;
	private static final int SNAPSHOT_TEXT_LIMIT = 3000;
	private static final int TEXT_LIMIT = 500;
	private static final Pattern PRIVATE_FIELD = Pattern.compile(
			"password|passwd|secret|token|authorization|cookie|api[-_ ]?key|credential", Pattern.CASE_INSENSITIVE);

	private final AtomicInteger sequence = new AtomicInteger();
	private final Consumer<Map<String, Object>> publish;

	ExecutionTrace(Consumer<Map<String, Object>> publish) {
		this.publish = publish;
	}

	BiConsumer<Map<String, Object>, Throwable> beginNode(SpiderNode node, Map<String, Object> variables) {
		int id = nextEvent();
		if(id == 0){
			return null;
		}

		Object input = sample(variables);
		long started = System.nanoTime();
		return (output, failure) -> {
			double durationMs = (System.nanoTime() - started) / 1_000_000.0;
			Map<String, Object> event = entry(id, "node", failure == null ? "completed" : "failed");
			event.put("nodeId", node.getNodeId());
			event.put("nodeName", node.getNodeName());
			event.put("durationMs", durationMs);
			event.put("input", input);
			event.put("output", sample(output));
			if(failure != null){
				event.put("error", describe(failure));
			}
			publish.accept(event);
		};
	}

	void edge(SpiderNode from, SpiderNode to, String condition, String status, Throwable failure) {
		int id = nextEvent();
		if(id == 0){
			return;
		}
		Map<String, Object> event = entry(id, "edge", status);
		event.put("fromId", from.getNodeId());
		event.put("fromName", from.getNodeName());
		event.put("nodeId", to.getNodeId());
		event.put("nodeName", to.getNodeName());
		event.put("condition", shorten(condition));
		if(failure != null){
			event.put("error", describe(failure));
		}
		publish.accept(event);
	}

	private int nextEvent() {
		int id = sequence.incrementAndGet();
		if(id == EVENT_LIMIT + 1){
			publish.accept(Map.of("kind", "limit", "count", EVENT_LIMIT));
		}
		return id <= EVENT_LIMIT ? id : 0;
	}

	private Map<String, Object> entry(int id, String kind, String status) {
		Map<String, Object> event = new LinkedHashMap<>();
		event.put("sequence", id);
		event.put("kind", kind);
		event.put("status", status);
		return event;
	}

	private List<String> describe(Throwable failure) {
		List<String> causes = new ArrayList<>();
		for(Throwable cause = failure; cause != null && causes.size() < 5; cause = cause.getCause()){
			causes.add(shorten(cause.getClass().getSimpleName() + ": " + Objects.toString(cause.getMessage(), "")));
		}
		return causes;
	}

	private Object sample(Object value) {
		try {
			return new Snapshot().value(value, 0);
		} catch (RuntimeException e) {
			return "变量暂不可预览";
		}
	}

	private static String shorten(String text) {
		if(text == null || text.length() <= TEXT_LIMIT){
			return text;
		}
		int end = Character.isHighSurrogate(text.charAt(TEXT_LIMIT - 1)) ? TEXT_LIMIT - 1 : TEXT_LIMIT;
		return text.substring(0, end) + "…";
	}

	private static class Snapshot {
		private int remaining = VALUE_LIMIT;
		private int textRemaining = SNAPSHOT_TEXT_LIMIT;

		Object value(Object value, int depth) {
			remaining--;
			if(value == null || value instanceof Boolean || value instanceof Integer
					|| value instanceof Short || value instanceof Byte){
				return value;
			}
			if(value instanceof String text){
				return previewText(text);
			}
			if(value instanceof BigDecimal || value instanceof BigInteger || value instanceof Long
					|| value instanceof Float || value instanceof Double || value instanceof Character){
				return shorten(value.toString());
			}
			if(value instanceof SpiderResponse response){
				// 响应摘要使用元数据，正文由已有请求调试功能按需读取
				return Map.of("statusCode", response.getStatusCode(),
						"contentType", shorten(Objects.toString(response.getContentType(), "")));
			}
			if(depth >= 3){
				return "[" + value.getClass().getSimpleName() + "]";
			}
			if(value instanceof Map<?, ?> map){
				return map(map, depth);
			}
			if(value instanceof Collection<?> collection){
				return list(collection.iterator(), collection.size(), depth);
			}
			if(value.getClass().isArray()){
				int size = Array.getLength(value);
				List<Object> values = new ArrayList<>();
				for(int i = 0; i < size && hasSpace(); i++){
					values.add(value(Array.get(value, i), depth + 1));
				}
				addRemainder(values, size);
				return values;
			}
			return "[" + value.getClass().getSimpleName() + "]";
		}

		private Map<String, Object> map(Map<?, ?> map, int depth) {
			Map<String, Object> sample = new LinkedHashMap<>();
			for(Map.Entry<?, ?> entry : map.entrySet()){
				if(!hasSpace()){
					sample.put("…", "部分字段已省略");
					break;
				}
				String key = entry.getKey() instanceof String name ? name : Objects.toString(entry.getKey(), "");
				if(PRIVATE_FIELD.matcher(key).find()){
					remaining--;
					sample.put(previewText(key), "已隐藏");
				}else{
					sample.put(previewText(key), value(entry.getValue(), depth + 1));
				}
			}
			return sample;
		}

		private List<Object> list(Iterator<?> iterator, int size, int depth) {
			List<Object> values = new ArrayList<>();
			while(hasSpace() && iterator.hasNext()){
				values.add(value(iterator.next(), depth + 1));
			}
			addRemainder(values, size);
			return values;
		}

		private boolean hasSpace() {
			return remaining > 0 && textRemaining > 0;
		}

		private String previewText(String text) {
			int end = Math.min(text.length(), Math.min(TEXT_LIMIT, textRemaining));
			if(end > 0 && end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))){
				end--;
			}
			textRemaining -= end;
			return end == text.length() ? text : text.substring(0, end) + "…";
		}

		private void addRemainder(List<Object> values, int size) {
			if(values.size() < size){
				values.add("… 另有 " + (size - values.size()) + " 项");
			}
		}
	}
}
