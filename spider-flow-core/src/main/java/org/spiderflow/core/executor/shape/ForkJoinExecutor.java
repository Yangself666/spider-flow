package org.spiderflow.core.executor.shape;

import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.Spider;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 等待执行结束执行器
 * 
 */
@Component
public class ForkJoinExecutor implements ShapeExecutor {

	/**
	 * 缓存已完成节点的变量
	 */
	private Map<String, Map<String, Object>> cachedVariables = new HashMap<>();
	
	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
	}

	@Override
	public String supportShape() {
		return "forkJoin";
	}

	@Override
	public boolean allowExecuteNext(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		String key = context.getId() + "-" + node.getNodeId();
		Map<String, Map<String, Object>> pageCache = Spider.pageJoinCache();
		Map<String, Map<String, Object>> cache = pageCache == null ? cachedVariables : pageCache;
		synchronized (node){
			boolean isDone = Spider.isNodeDone(node);
			Map<String, Object> cached = cache.get(key);
			if(!isDone){
				if(cached == null){
					cached = new HashMap<>();
					cache.put(key, cached);
				}
				cached.putAll(variables);
			}else if(cached != null){
				//将缓存的变量存入到当前变量中,传递给下一级
				variables.putAll(cached);
				cache.remove(key);
			}
			return isDone;
		}
	}
}
