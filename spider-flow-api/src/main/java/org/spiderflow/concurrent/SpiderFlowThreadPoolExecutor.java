package org.spiderflow.concurrent;

import org.spiderflow.model.SpiderNode;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class SpiderFlowThreadPoolExecutor {

	/**
	 * 最大线程数
	 */
	private int maxThreads;

	/**
	 * 真正线程池
	 */
	private ThreadPoolExecutor executor;

	// 调度端和节点执行端独立，避免多个流程互相等待工作线程
	private final ExecutorService jobs;

	/**
	 * 线程number计数器
	 */
	private final AtomicInteger poolNumber = new AtomicInteger(1);

	/**
	 * ThreadGroup
	 */
	private static final ThreadGroup SPIDER_FLOW_THREAD_GROUP = new ThreadGroup("spider-flow-group");

	/**
	 * 线程名称前缀
	 */
	private static final String THREAD_POOL_NAME_PREFIX = "spider-flow-";

	public SpiderFlowThreadPoolExecutor(int maxThreads) {
		super();
		this.maxThreads = maxThreads;
		this.jobs = Executors.newFixedThreadPool(maxThreads, Thread.ofVirtual().name("spider-job-", 1).factory());
		//创建线程池实例
		this.executor = new ThreadPoolExecutor(maxThreads, maxThreads, 10, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), runnable -> {
			//重写线程名称
			return new Thread(SPIDER_FLOW_THREAD_GROUP, runnable, THREAD_POOL_NAME_PREFIX + poolNumber.getAndIncrement());
		});
	}

	public Future<?> submit(Runnable runnable){
		return jobs.submit(runnable);
	}


	/**
	 * 创建子线程池
	 * @param threads	线程池大小
	 * @return
	 */
	public SubThreadPoolExecutor createSubThreadPoolExecutor(int threads,ThreadSubmitStrategy submitStrategy){
		return new SubThreadPoolExecutor(Math.min(maxThreads, threads),submitStrategy);
	}

	/**
	 * 子线程池
	 */
	public class SubThreadPoolExecutor{

		private final int threads;
		private final ThreadSubmitStrategy submitStrategy;
		private int active;

		public SubThreadPoolExecutor(int threads, ThreadSubmitStrategy submitStrategy) {
			this.threads = threads;
			this.submitStrategy = submitStrategy;
		}

		public synchronized <T> Future<T> submitAsync(Runnable runnable, T value, SpiderNode node){
			SpiderFutureTask<T> future = new SpiderFutureTask<>(runnable, value, node, this) {
				@Override
				protected void done() {
					completed();
				}
			};
			submitStrategy.add(future);
			dispatch();
			return future;
		}

		// 完成一个节点后按提交策略补位，等待队列不占用工作线程
		private void dispatch(){
			while(active < threads && !submitStrategy.isEmpty()){
				active++;
				executor.execute(submitStrategy.get());
			}
		}

		private synchronized void completed(){
			active--;
			dispatch();
			notifyAll();
		}

		public synchronized void awaitCompletion(Iterable<Future<?>> queue) throws InterruptedException {
			for(Future<?> future : queue){
				if(future.isDone()){
					return;
				}
			}
			wait();
		}

		public synchronized void awaitTermination(){
			while(active > 0){
				try {
					wait();
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
			}
		}
	}
}
