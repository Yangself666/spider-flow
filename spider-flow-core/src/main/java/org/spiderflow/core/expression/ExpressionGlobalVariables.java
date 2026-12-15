package org.spiderflow.core.expression;

import java.util.HashMap;
import java.util.Map;
import java.util.Collections;

public class ExpressionGlobalVariables {

	// 发布只读快照，编辑器和运行线程可同时遍历变量
	private static volatile Map<String, String> variables = Collections.emptyMap();

	public static void reset(Map<String, String> map){
		variables = Collections.unmodifiableMap(new HashMap<>(map));
	}

	public static Map<String, String> getVariables(){
		return variables;
	}
}
