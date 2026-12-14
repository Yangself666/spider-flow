package org.spiderflow.controller;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import org.spiderflow.core.executor.shape.TransformExecutor;
import org.spiderflow.model.JsonBean;
import org.spiderflow.model.SpiderNode;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TransformController {

	private final TransformExecutor executor;

	public TransformController(TransformExecutor executor) {
		this.executor = executor;
	}

	@PostMapping("/spider/transform/preview")
	public JsonBean<?> preview(@RequestParam String configuration, @RequestParam String sample) {
		try {
			JSONObject variables = JSON.parseObject(sample);
			JSONObject properties = JSON.parseObject(configuration);
			if(variables == null || properties == null){
				throw new IllegalArgumentException("试跑变量和节点配置需要是 JSON 对象");
			}
			SpiderNode node = new SpiderNode();
			node.setJsonProperty(properties);
			return new JsonBean<>(executor.transform(node, variables));
		} catch (RuntimeException e) {
			return new JsonBean<>(0, e.getMessage());
		}
	}
}
