package org.spiderflow.context;

import org.spiderflow.model.SpiderNode;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 每次运行独立的暂停状态，等待期间由原执行线程保留局部队列和节点输入
 */
public final class RunControl {

	private final Consumer<Map<String, Object>> listener;
	private boolean closed;
	private Pending pending;

	private static final class Pending {
		final String token = UUID.randomUUID().toString();
		final Map<String, Object> info = new LinkedHashMap<>();
		String decision;

		Pending(String status) {
			info.put("status", status);
			info.put("token", token);
		}
	}

	public RunControl(Consumer<Map<String, Object>> listener) {
		this.listener = listener;
	}

	public synchronized Map<String, Object> state() {
		return pending == null ? Map.of("status", closed ? "stopping" : "running") : new LinkedHashMap<>(pending.info);
	}

	public synchronized boolean command(String action, String token) {
		if(closed){
			return false;
		}
		if("pause".equals(action) && pending == null){
			pending = new Pending("paused");
		}else{
			// 只允许处理界面所显示的那一次暂停，防止重复点击误操作下一条
			if(pending == null || !pending.token.equals(token)){
				return false;
			}
			boolean error = "error".equals(pending.info.get("status"));
			if(error ? !"retry".equals(action) && !"skip".equals(action) : !"continue".equals(action)){
				return false;
			}
			pending.decision = action;
			pending = null;
			notifyAll();
		}
		listener.accept(state());
		return true;
	}

	public synchronized boolean awaitReady() {
		while(!closed && pending != null){
			awaitSignal(0);
		}
		return !closed;
	}

	public synchronized String awaitDecision(SpiderNode node, Throwable error, Object page, Integer row, int attempt) {
		// 并行节点同时失败时逐个交给用户处理，各自保留自己的重试输入
		if(!awaitReady()){
			return "stop";
		}
		Pending current = new Pending("error");
		current.info.put("nodeId", node.getNodeId());
		current.info.put("nodeName", node.getNodeName());
		current.info.put("page", page);
		current.info.put("row", row);
		current.info.put("attempt", attempt);
		String message = error.getClass().getSimpleName() + " " + String.valueOf(error.getMessage());
		current.info.put("message", message.substring(0, Math.min(message.length(), 500)));
		pending = current;
		listener.accept(state());
		while(!closed && current.decision == null){
			awaitSignal(0);
		}
		return closed ? "stop" : current.decision;
	}

	public synchronized boolean awaitRetry(int delay) {
		long end = System.nanoTime() + delay * 1_000_000L;
		while(!closed && System.nanoTime() < end){
			awaitSignal(Math.max(1, (end - System.nanoTime()) / 1_000_000));
		}
		return awaitReady();
	}

	private void awaitSignal(long millis) {
		try {
			wait(millis);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			close();
			throw new IllegalStateException("等待任务恢复时被中断", e);
		}
	}

	public synchronized void close() {
		closed = true;
		pending = null;
		notifyAll();
	}
}
