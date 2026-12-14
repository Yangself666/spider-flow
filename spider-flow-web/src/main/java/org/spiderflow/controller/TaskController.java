package org.spiderflow.controller;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.job.SpiderJob;
import org.spiderflow.core.model.Task;
import org.spiderflow.core.service.TaskService;
import org.spiderflow.model.JsonBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;

@RestController
@RequestMapping("/task")
public class TaskController {

	@Autowired
	private TaskService taskService;

	@RequestMapping("/list")
	public IPage<Task> list(@RequestParam(name = "page", defaultValue = "1") Integer page, @RequestParam(name = "limit", defaultValue = "1") Integer size,String flowId){
		IPage<Task> tasks = taskService.page(new Page<>(page,size),new QueryWrapper<Task>().eq("flow_id",flowId).last("order by isnull(end_time) desc,end_time desc"));
		for(Task task : tasks.getRecords()){
			SpiderContext context = SpiderJob.getSpiderContext(task.getId());
			if(context != null){
				task.setExecution(context.control().state());
			}
		}
		return tasks;
	}

	@PostMapping("/control")
	public JsonBean<Boolean> control(@RequestParam Integer id, @RequestParam String action,
			@RequestParam(required = false) String token) {
		SpiderContext context = SpiderJob.getSpiderContext(id);
		if(context == null || !context.isRunning() || !context.control().command(action, token)){
			return new JsonBean<>(0, "任务状态已变化，请刷新后重试");
		}
		return new JsonBean<>(true);
	}

	/**
	 * 停止执行任务
	 * @param id
	 * @return
	 */
	@RequestMapping("/stop")
	public JsonBean<Boolean> stop(Integer id){
		SpiderContext context = SpiderJob.getSpiderContext(id);
		if(context != null){
			context.setRunning(false);
		}
		return new JsonBean<>(context != null);
	}

	@RequestMapping("/remove")
	public JsonBean<Boolean> remove(Integer id){
		//删除任务记录之前先停止
		SpiderContext context = SpiderJob.getSpiderContext(id);
		if(context != null){
			context.setRunning(false);
		}
		return new JsonBean<>(taskService.removeById(id));
	}
}
