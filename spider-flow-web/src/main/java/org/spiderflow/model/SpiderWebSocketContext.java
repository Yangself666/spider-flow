package org.spiderflow.model;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONWriter;
import org.apache.commons.lang3.time.DateFormatUtils;
import org.spiderflow.context.SpiderContext;
import org.spiderflow.core.serializer.FastJsonSerializer;

import jakarta.websocket.Session;
import java.io.IOException;
import java.util.Date;
import java.util.Map;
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

    private final transient ExecutionTrace trace = new ExecutionTrace(this::writeTrace);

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
        return trace.beginNode(node, variables);
    }

    @Override
    public void traceEdge(SpiderNode from, SpiderNode to, String condition, String status, Throwable failure) {
        trace.edge(from, to, condition, status, failure);
    }

    private void writeTrace(Map<String, Object> event) {
        try {
            sendText(JSON.toJSONString(new WebSocketEvent<>("trace", event), JSONWriter.Feature.WriteNulls));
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
