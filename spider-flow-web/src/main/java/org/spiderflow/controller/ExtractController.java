package org.spiderflow.controller;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.spiderflow.core.executor.shape.ExtractExecutor;
import org.spiderflow.model.JsonBean;
import org.spiderflow.model.SpiderNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ExtractController {

	private final ExtractExecutor executor;

	public ExtractController(ExtractExecutor executor) {
		this.executor = executor;
	}

	@PostMapping("/spider/extract/preview")
	public JsonBean<?> preview(@RequestParam String configuration, @RequestParam String sample) {
		try {
			JSONObject fields = JSON.parseObject(configuration);
			if(fields == null || sample.isBlank()){
				throw new IllegalArgumentException("请提供提取规则和样例内容");
			}
			SpiderNode node = new SpiderNode();
			node.setJsonProperty(fields);
			// 直接使用粘贴的正文，试跑时无需执行输入表达式或上游请求
			return new JsonBean<>(executor.extract(node, sample));
		} catch (RuntimeException e) {
			return new JsonBean<>(0, e.getMessage());
		}
	}
}
