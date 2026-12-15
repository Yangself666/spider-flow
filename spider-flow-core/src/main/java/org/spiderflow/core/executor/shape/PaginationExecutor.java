package org.spiderflow.core.executor.shape;

import org.apache.commons.lang3.StringUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.Spider;
import org.spiderflow.executor.ShapeExecutor;
import org.spiderflow.model.SpiderNode;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class PaginationExecutor implements ShapeExecutor {

	private static final Logger logger = LoggerFactory.getLogger(PaginationExecutor.class);

	private final Spider spider;

	public PaginationExecutor(Spider spider) {
		this.spider = spider;
	}

	@Override
	public String supportShape() {
		return "pagination";
	}

	@Override
	public void execute(SpiderNode node, SpiderContext context, Map<String, Object> variables) {
		int pageNumber = readNumber(node, "pageStart", 1, 0);
		int pageSize = readNumber(node, "pageSize", 10, 1);
		int maxPages = readNumber(node, "maxPages", 0, 0);
		PagePolicy policy = new PagePolicy(node, pageSize, maxPages, variables);
		if(context.testPageLimit() > 0 && (maxPages == 0 || context.testPageLimit() < maxPages)){
			maxPages = context.testPageLimit();
		}
		int step = readNumber(node, "pageStep", 1, 1);
		int completedPages = 0;
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("status", "running");
		result.put("completedPages", 0);
		result.put("lastCompletedPage", null);
		variables.put("paginationResult", result);

		while(context.isRunning()){
			result.put("pageNumber", pageNumber);
			Map<String, Object> pageVariables = new HashMap<>(variables);
			pageVariables.remove("ex");
			pageVariables.put("pageNumber", pageNumber);
			pageVariables.put("pageSize", pageSize);
			policy.prepare(pageVariables);
			logger.info("开始处理第{}页", pageNumber);
			Boolean hasNext;
			try {
				hasNext = spider.executePage(node, context, pageVariables, policy);
			} catch (RuntimeException e) {
				result.put("status", "failed");
				throw new IllegalStateException("第" + pageNumber + "页处理失败", e);
			}
			if(hasNext == null){
				break;
			}
			result.put("completedPages", ++completedPages);
			result.put("lastCompletedPage", pageNumber);
			logger.info("第{}页处理结束", pageNumber);
			if(!hasNext){
				result.put("status", "completed");
				return;
			}
			if(maxPages > 0 && completedPages >= maxPages){
				result.put("status", "limit");
				return;
			}
			pageNumber = Math.addExact(pageNumber, step);
		}
		// 主动结束时保留已完整处理的页数，区分正常结束、任务失败和外部取消
		if(context.getFailure() != null){
			result.put("status", "failed");
			throw context.getFailure();
		}
		result.put("status", context.isCompletedByControl() ? "completed" : "cancelled");
	}

	private int readNumber(SpiderNode node, String key, int defaultValue, int min) {
		String configured = node.getStringJsonValue(key);
		int value = StringUtils.isBlank(configured) ? defaultValue : Integer.parseInt(configured.trim());
		if(value < min){
			throw new IllegalArgumentException(key + " 至少为 " + min);
		}
		return value;
	}
}
