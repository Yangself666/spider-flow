package org.spiderflow.model;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.serializer.FastJsonSerializer;

import jakarta.websocket.Session;
import java.io.IOException;
import java.util.Date;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.BiConsumer;

/**
 * WebSocket通讯中爬虫的上下文域
 *
 * @author Administrator
 */
public class SpiderWebSocketContext extends SpiderContext {

    private static final long serialVersionUID = -1205530535069540245L;

    private Session session;

    private boolean debug;
    private boolean preview = true;
    private int pages = 2;
    private int rows = 10;
    private SpiderNode target;
    private final AtomicReference<SpiderNode> resultTarget = new AtomicReference<>();
    private final Set<SpiderNode> dependencies = Collections.newSetFromMap(new IdentityHashMap<>());
    private Consumer<Map<String, Object>> capture;

    public void configureTest(boolean preview, int pages, int rows) {
        this.preview = preview;
        this.pages = pages;
        this.rows = rows;
    }

    public void previewResult(SpiderNode node) {
        resultTarget.set(node);
    }

    public void stopAt(SpiderNode target, Consumer<Map<String, Object>> capture) {
        this.target = target;
        this.capture = capture;
        // 按对象身份回溯依赖，避免回连重复遍历和同名节点误匹配
        Deque<SpiderNode> pending = new ArrayDeque<>();
        pending.add(target);
        while(!pending.isEmpty()){
            SpiderNode current = pending.removeFirst();
            if(dependencies.add(current)){
                pending.addAll(current.previousNodes());
            }
        }
    }

    @Override
    public boolean includeTestNode(SpiderNode node) {
        return target == null || dependencies.contains(node);
    }

    @Override
    public boolean isEditorTest() {
        return true;
    }

    @Override
    public boolean isTargetedTest() {
        return target != null;
    }

    @Override
    public boolean previewWrites() {
        return preview;
    }

    @Override
    public int testPageLimit() {
        return pages;
    }

    @Override
    public int testRowLimit() {
        return rows;
    }

    private final transient ExecutionTrace trace = new ExecutionTrace(event -> writePreview("trace", event));

    private Object lock = new Object();

    public SpiderWebSocketContext(Session session) {
        this.session = session;
    }

    @Override
    public boolean supportsInteraction() {
        return true;
    }

    @Override
    protected void onControlChange(Map<String, Object> state) {
        write(new WebSocketEvent<>("control", state));
    }

    @Override
    public boolean isDebug() {
        return debug;
    }

    public void setDebug(boolean debug) {
        this.debug = debug;
    }

    @Override
    public void addOutput(SpiderOutput output) {
        this.write(new WebSocketEvent<>("output", output));
    }

    public void log(SpiderLog log) {
        write(new WebSocketEvent<>("log", DateFormatUtils.format(new Date(), "yyyy-MM-dd HH:mm:ss.SSS"), log));
    }

    public <T> void write(WebSocketEvent<T> event) {
        try {
            sendText(FastJsonSerializer.toDisplayJson(event));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public BiConsumer<Map<String, Object>, Throwable> beginNodeTrace(SpiderNode node, Map<String, Object> variables) {
        var event = trace.beginNode(node, variables);
        // 结果只展示目标节点首次执行，继续执行时仍允许下游正常运行
        boolean previewNode = resultTarget.compareAndSet(node, null);
        if(!previewNode && node != target){
            return event;
        }
        // 仅保留选中节点首次执行前的输入，子流程中的同名节点通过对象身份区分
        if(capture != null){
            try {
                capture.accept(DebugInput.copy(variables));
            } catch (RuntimeException error) {
                setFailure(error);
                setRunning(false);
                if(event != null){
                    event.accept(variables, error);
                }
                throw error;
            } finally {
                capture = null;
            }
        }
        Map<String, Object> before = new HashMap<>(variables);
        return (output, failure) -> {
            if(event != null){
                event.accept(output, failure);
            }
            if(previewNode){
                writePreview("nodeResult", trace.result(before, output, failure));
            }
            if(node != target){
                return;
            }
            if(failure != null){
                setFailure(new IllegalStateException("测试节点执行失败：" + failure.getMessage(), failure));
            }
            completeByControl();
            stop();
        };
    }

    @Override
    public void traceEdge(SpiderNode from, SpiderNode to, String condition, String status, Throwable failure) {
        trace.edge(from, to, condition, status, failure);
    }

    private void writePreview(String type, Map<String, Object> event) {
        try {
            sendText(JSON.toJSONString(new WebSocketEvent<>(type, event), JSONWriter.Feature.WriteNulls));
        } catch (IOException | RuntimeException ignored) {
        }
    }

    private void sendText(String message) throws IOException {
        synchronized (session) {
            if(session.isOpen()){
                session.getBasicRemote().sendText(message);
            }
        }
    }

    @Override
    public void pause(String nodeId, String event, String key, Object value) {
        if(this.debug && this.isRunning()) {
            synchronized (this) {
                if(this.debug && this.isRunning()) {
                    synchronized (lock) {
                        try {
                            write(new WebSocketEvent<>("debug", new DebugInfo(nodeId, event, key, value)));
                            lock.wait();
                        } catch (InterruptedException ignored) {
                        }
                    }
                }
            }
        }
    }

    @Override
    public void resume() {
        if(this.debug){
            synchronized (lock){
                lock.notify();
            }
        }
    }

    @Override
    public void stop() {
        if(this.debug){
            synchronized (lock){
                lock.notifyAll();
            }
        }
    }

    class DebugInfo{

        private String nodeId;

        private String event;

        private String key;

        private Object value;

        public DebugInfo(String nodeId, String event, String key, Object value) {
            this.nodeId = nodeId;
            this.event = event;
            this.key = key;
            this.value = value;
        }

        public String getNodeId() {
            return nodeId;
        }

        public void setNodeId(String nodeId) {
            this.nodeId = nodeId;
        }

        public String getEvent() {
            return event;
        }

        public void setEvent(String event) {
            this.event = event;
        }

        public String getKey() {
            return key;
        }

        public void setKey(String key) {
            this.key = key;
        }

        public Object getValue() {
            return value;
        }

        public void setValue(Object value) {
            this.value = value;
        }
    }
}
