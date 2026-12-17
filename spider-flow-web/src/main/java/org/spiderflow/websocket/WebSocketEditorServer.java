package org.spiderflow.websocket;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.alibaba.fastjson2.JSONReader;
import org.spiderflow.core.Spider;
import org.spiderflow.core.utils.SpiderFlowUtils;
import org.spiderflow.model.SpiderWebSocketContext;
import org.spiderflow.model.WebSocketEvent;
import org.springframework.stereotype.Component;

import jakarta.websocket.OnClose;
import jakarta.websocket.OnMessage;
import jakarta.websocket.Session;
import org.spiderflow.model.SpiderNode;
import org.spiderflow.model.DebugInput;

import java.util.*;
import java.util.concurrent.TimeUnit;
import jakarta.websocket.server.ServerEndpoint;

/**
 * WebSocket通讯编辑服务
 *
 * @author Administrator
 */
@ServerEndpoint("/ws")
@Component
public class WebSocketEditorServer {

    public static Spider spider;

    private volatile SpiderWebSocketContext context;
    private volatile Snapshot snapshot;

    private record Snapshot(String id, String shape, Map<String, Object> input, Map<String, String> cookies) {}

    private static int limit(JSONObject event, String key, int defaults) {
        int value = event.getIntValue(key, defaults);
        if(value < 0){
            throw new IllegalArgumentException("测试上限不能为负数");
        }
        return value;
    }

    private SpiderNode findNode(SpiderNode root, String id) {
        Set<SpiderNode> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<SpiderNode> queue = new ArrayDeque<>();
        queue.add(root);
        while(!queue.isEmpty()){
            SpiderNode node = queue.removeFirst();
            if(!visited.add(node)){
                continue;
            }
            if(node.getNodeId().equals(id)){
                return node;
            }
            queue.addAll(node.getNextNodes());
        }
        throw new IllegalArgumentException("选中节点无法从开始节点到达");
    }

    private void executeTest(JSONObject event, SpiderWebSocketContext run, SpiderNode root) {
        run.configureTest(!Boolean.TRUE.equals(event.getBoolean("allowWrites")),
                limit(event, "maxPages", 2), limit(event, "maxRows", 10));
        String mode = event.getString("mode");
        if(mode == null || "all".equals(mode)){
            spider.runWithTest(root, run);
            return;
        }
        SpiderNode target = findNode(root, event.getString("nodeId"));
        String shape = target.getStringJsonValue("shape", "");
        if(!Set.of("request","variable","extract","transform","branch","executeSql","output","function").contains(shape)){
            throw new IllegalArgumentException("请选择请求、数据处理、判断或输出节点");
        }
        run.previewResult(target);
        if("until".equals(mode)){
            snapshot = null;
            run.stopAt(target, input -> snapshot = new Snapshot(target.getNodeId(), shape, input,
                    new HashMap<>(run.getCookieContext())));
            spider.runWithTest(root, run);
            if(snapshot == null && run.isRunning()){
                throw new IllegalStateException("本次执行未到达目标节点，请检查分支和测试上限");
            }
            return;
        }
        Snapshot saved = snapshot;
        if(saved == null || !saved.id().equals(target.getNodeId()) || !saved.shape().equals(shape)){
            throw new IllegalArgumentException("请先执行到此节点以获取输入");
        }
        if("single".equals(mode)){
            run.stopAt(target, null);
        }else if(!"from".equals(mode)){
            throw new IllegalArgumentException("未知的测试方式");
        }
        run.getCookieContext().putAll(saved.cookies());
        spider.runWithTest(root, run, target, DebugInput.copy(saved.input()));
    }

    @OnMessage
    public void onMessage(String message, Session session) {
        JSONObject event = JSON.parseObject(message, JSONReader.Feature.AllowUnQuotedFieldNames);
        String eventType = event.getString("eventType");
        boolean isDebug = "debug".equalsIgnoreCase(eventType);
        SpiderWebSocketContext current = context;
        if ("test".equalsIgnoreCase(eventType) || isDebug) {
            if(current != null){
                current.write(new WebSocketEvent<>("error", "已有运行中的任务"));
                return;
            }
            SpiderWebSocketContext run = new SpiderWebSocketContext(session);
            run.setDebug(isDebug);
            session.setMaxIdleTimeout(0);
            context = run;
            new Thread(() -> {
                try {
                    String xml = event.getString("message");
                    if (xml == null) {
                        throw new IllegalArgumentException("缺少流程 XML");
                    }
                    executeTest(event, run, SpiderFlowUtils.loadXMLFromString(xml));
                } catch (RuntimeException e) {
                    run.write(new WebSocketEvent<>("error", e.getMessage()));
                } finally {
                    run.setRunning(false);
                    // 快照只属于当前编辑器连接，关闭连接或超时后释放
                    context = null;
                    if(session.isOpen()){
                        session.setMaxIdleTimeout(TimeUnit.MINUTES.toMillis(10));
                    }else{
                        snapshot = null;
                    }
                    Snapshot saved = snapshot;
                    run.write(new WebSocketEvent<>("finish", saved == null ? null : saved.id()));
                }
            }).start();
        } else if ("control".equals(eventType) && current != null) {
            if(!current.control().command(event.getString("action"), event.getString("token"))){
                current.write(new WebSocketEvent<>("control", current.control().state()));
            }
        } else if ("stop".equals(eventType) && current != null) {
            current.setRunning(false);
            current.stop();
        } else if("resume".equalsIgnoreCase(eventType) && current != null){
            current.resume();
        }
    }

    @OnClose
    public void onClose(Session session) {
        snapshot = null;
        SpiderWebSocketContext current = context;
        if(current != null){
            current.setRunning(false);
            current.stop();
        }
    }
}
