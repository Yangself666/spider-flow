package org.spiderflow.core.executor.shape;

import org.spiderflow.model.SpiderNode;

import java.lang.reflect.Array;
import java.util.Collection;
import java.util.Map;

final class NodeValues {

	private NodeValues() {}

	static String output(SpiderNode node, String key, String fallback) {
		return outputName(node.getStringJsonValue(key, fallback));
	}

	static String outputName(String value) {
		String name = value.trim();
		if("ex".equals(name) || !name.matches("[\\p{L}_][\\p{L}\\p{N}_]*")){
			throw new IllegalArgumentException("输出变量名无效：" + name);
		}
		return name;
	}

	static boolean empty(Object value) {
		return value == null || value instanceof CharSequence text && text.toString().isBlank()
				|| value instanceof Collection<?> items && items.isEmpty()
				|| value instanceof Map<?, ?> map && map.isEmpty()
				|| value.getClass().isArray() && Array.getLength(value) == 0;
	}
}
