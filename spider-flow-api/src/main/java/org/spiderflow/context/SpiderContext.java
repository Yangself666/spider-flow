package org.spiderflow.context;

import org.spiderflow.concurrent.SpiderFlowThreadPoolExecutor.SubThreadPoolExecutor;
import org.spiderflow.model.SpiderNode;
import org.spiderflow.model.SpiderOutput;

import java.util.*;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.function.BiConsumer;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.function.BooleanSupplier;

/**
 * 爬虫上下文
 * @author jmxd
 *
 */
public class SpiderContext extends HashMap<String, Object>{
	
	private String id = UUID.randomUUID().toString().replace("-", "");

	/**
	 * 流程ID
	 */
	private String flowId;
	
	private static final long serialVersionUID = 8379177178417619790L;

	/**
	 * 流程执行线程
	 */
	private SubThreadPoolExecutor threadPool;

	/**
	 * 根节点
	 */
	private SpiderNode rootNode;

	/**
	 * 爬虫是否运行中
	 */
	private volatile boolean running = true;

	private final transient RunControl control = new RunControl(this::onControlChange);

	public RunControl control() {
		return control;
	}

	public boolean supportsInteraction() {
		return false;
	}

	protected void onControlChange(Map<String, Object> state) {
	}

	private volatile RuntimeException failure;

	private volatile boolean completedByControl;

	public boolean isCompletedByControl() {
		return completedByControl;
	}

	public void completeByControl() {
		completedByControl = true;
		setRunning(false);
	}

	public RuntimeException getFailure() {
		return failure;
	}

	public void setFailure(RuntimeException failure) {
		this.failure = failure;
	}

	/**
	 * Future队列
	 */
	private LinkedBlockingQueue<Future<?>> futureQueue = new LinkedBlockingQueue<>();

	/**
	 * Cookie上下文
	 */
	private CookieContext cookieContext = new CookieContext();

	private final transient Map<SpiderNode, Map<String, Object>> joinCache = new HashMap<>();

	public Map<SpiderNode, Map<String, Object>> joinCache(){
		return joinCache;
	}

	private final transient Deque<BooleanSupplier> pendingLoops = new ConcurrentLinkedDeque<>();

	public Deque<BooleanSupplier> pendingLoops(){
		return pendingLoops;
	}

	public boolean includeTestNode(SpiderNode node){
		return true;
	}

	public boolean isEditorTest(){
		return false;
	}

	public boolean isTargetedTest(){
		return false;
	}

	public boolean previewWrites(){
		return false;
	}

	public int testRowLimit(){
		return 0;
	}

	public int testPageLimit(){
		return 0;
	}

	public List<SpiderOutput> getOutputs() {
		return Collections.emptyList();
	}

	public <T> T get(String key){
		return (T) super.get(key);
	}

	public <T> T get(String key,T defaultValue){
		T value = this.get(key);
		return value == null ? defaultValue : value;
	}

	public String getFlowId() {
		return flowId;
	}

	public void setFlowId(String flowId) {
		this.flowId = flowId;
	}

	public LinkedBlockingQueue<Future<?>> getFutureQueue() {
		return futureQueue;
	}

	public boolean isRunning() {
		return running;
	}

	public void setRunning(boolean running) {
		this.running = running;
		if(!running){
			control.close();
		}
	}

	public void addOutput(SpiderOutput output){

	}

	public SubThreadPoolExecutor getThreadPool() {
		return threadPool;
	}

	public void setThreadPool(SubThreadPoolExecutor threadPool) {
		this.threadPool = threadPool;
	}

	public SpiderNode getRootNode() {
		return rootNode;
	}

	public void setRootNode(SpiderNode rootNode) {
		this.rootNode = rootNode;
	}
	
	public String getId() {
		return id;
	}
	
	public CookieContext getCookieContext() {
		return cookieContext;
	}

	public boolean isDebug(){
		return false;
	}

	public BiConsumer<Map<String, Object>, Throwable> beginNodeTrace(SpiderNode node, Map<String, Object> variables) {
		return null;
	}

	public void traceEdge(SpiderNode from, SpiderNode to, String condition, String status, Throwable failure) {
	}

	public void pause(String nodeId,String event,String key,Object value){}

	public void resume(){}

	public void stop(){}

}
