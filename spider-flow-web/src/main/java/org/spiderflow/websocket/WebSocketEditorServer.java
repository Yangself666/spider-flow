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

    @OnMessage
    public void onMessage(String message, Session session) {
        JSONObject event = JSON.parseObject(message, JSONReader.Feature.AllowUnQuotedFieldNames);
        String eventType = event.getString("eventType");
        boolean isDebug = "debug".equalsIgnoreCase(eventType);
        if ("test".equalsIgnoreCase(eventType) || isDebug) {
            if(context != null && context.isRunning()){
                context.write(new WebSocketEvent<>("error", "已有运行中的任务"));
                return;
            }
            SpiderWebSocketContext run = new SpiderWebSocketContext(session);
            run.setDebug(isDebug);
            context = run;
            new Thread(() -> {
                try {
                    String xml = event.getString("message");
                    if (xml == null) {
                        throw new IllegalArgumentException("缺少流程 XML");
                    }
                    spider.runWithTest(SpiderFlowUtils.loadXMLFromString(xml), run);
                } catch (RuntimeException e) {
                    run.write(new WebSocketEvent<>("error", e.getMessage()));
                } finally {
                    run.setRunning(false);
                    run.write(new WebSocketEvent<>("finish", null));
                }
            }).start();
        } else if ("control".equals(eventType) && context != null) {
            if(!context.control().command(event.getString("action"), event.getString("token"))){
                context.write(new WebSocketEvent<>("control", context.control().state()));
            }
        } else if ("stop".equals(eventType) && context != null) {
            context.setRunning(false);
            context.stop();
        } else if("resume".equalsIgnoreCase(eventType) && context != null){
            context.resume();
        }
    }

    @OnClose
    public void onClose(Session session) {
        if(context != null){
            context.setRunning(false);
            context.stop();
        }
    }
}
