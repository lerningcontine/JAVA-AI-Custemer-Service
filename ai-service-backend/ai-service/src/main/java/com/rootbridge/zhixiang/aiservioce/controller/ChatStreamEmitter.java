package com.rootbridge.zhixiang.aiservioce.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.rootbridge.zhixiang.aiservioce.service.ChatCommand;
import com.rootbridge.zhixiang.aiservioce.service.ChatConversationService;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * 对话流式输出的 web 适配器：把 {@link ChatConversationService} 的业务事件
 * 序列化为 SSE（status → meta → delta* → done / error），并管理流式线程池与超时。
 */
@Component
public class ChatStreamEmitter {

    private static final long STREAM_TIMEOUT_MS = 240_000L;
    private static final int MAX_STREAM_THREADS = 4;

    private final ChatConversationService conversationService;
    private final ObjectMapper objectMapper;
    private final ExecutorService streamExecutor;

    public ChatStreamEmitter(ChatConversationService conversationService, ObjectMapper objectMapper) {
        this.conversationService = conversationService;
        this.objectMapper = objectMapper;
        AtomicInteger seq = new AtomicInteger();
        this.streamExecutor = Executors.newFixedThreadPool(MAX_STREAM_THREADS, r -> {
            Thread t = new Thread(r, "chat-stream-" + seq.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    /**
     * 打开一条 SSE 流并在后台线程执行对话：
     * {
     * @code command} 延迟解析，解析异常同样以 error 事件返回给前端。
     */
    public SseEmitter open(String userId, Supplier<ChatCommand> command) {
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MS);
        AtomicBoolean closed = new AtomicBoolean(false);
        emitter.onCompletion(() -> closed.set(true));
        emitter.onTimeout(() -> {
            closed.set(true);
            emitter.complete();
        });
        emitter.onError(e -> closed.set(true));

        streamExecutor.submit(() -> {
            try {
                conversationService.stream(command.get(), userId, new ChatConversationService.StreamSink() {
                    @Override
                    public void status(String stage, String text) {
                        sendIfOpen(emitter, closed, "status", Map.of("stage", stage, "text", text));
                    }

                    @Override
                    public void meta(Map<String, Object> meta) {
                        sendIfOpen(emitter, closed, "meta", meta);
                    }

                    @Override
                    public void delta(String content) {
                        sendIfOpen(emitter, closed, "delta", Map.of("content", content));
                    }

                    @Override
                    public void done(Map<String, Object> data) {
                        sendIfOpen(emitter, closed, "done", data);
                    }
                });
                emitter.complete();
            } catch (ChatConversationService.ClientClosedException e) {
                closed.set(true);
                try {
                    emitter.complete();
                } catch (Exception ignore) {
                    // 已断开
                }
            } catch (Exception e) {
                if (!closed.compareAndSet(false, true)) {
                    return;
                }
                try {
                    send(emitter, "error", Map.of("msg", ChatConversationService.friendlyError(e), "stage", "chat"));
                    emitter.complete();
                } catch (Exception ignore) {
                    // 客户端已断开
                }
            }
        });
        return emitter;
    }

    private void sendIfOpen(SseEmitter emitter, AtomicBoolean closed, String event, Object data) {
        if (closed.get()) {
            throw new ChatConversationService.ClientClosedException();
        }
        send(emitter, event, data);
    }

    private void send(SseEmitter emitter, String event, Object data) {
        try {
            String json = objectMapper.writeValueAsString(data);
            emitter.send(SseEmitter.event().name(event).data(json));
        } catch (IOException | IllegalStateException e) {
            throw new ChatConversationService.ClientClosedException();
        }
    }

    @PreDestroy
    public void shutdown() {
        streamExecutor.shutdownNow();
    }
}
