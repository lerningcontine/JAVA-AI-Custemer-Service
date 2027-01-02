package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.repository.SessionRecordRepository;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.Map;

/** 会话记录查询服务（只读视图，跨 AI 智能客服与人工客服） */
@Service
public class SessionRecordService {

    private final SessionRecordRepository repository;

    public SessionRecordService(SessionRecordRepository repository) {
        this.repository = repository;
    }

    public Map<String, Object> list(String keyword, String type, String status, String startDate, String endDate,
                                    String page, String size) {
        Map<String, String> params = new HashMap<>();
        params.put("keyword", keyword);
        params.put("type", type);
        params.put("status", status);
        params.put("startDate", startDate);
        params.put("endDate", endDate);
        params.put("page", page);
        params.put("size", size);
        return repository.list(params);
    }

    /** 会话详情；不存在返回 null */
    public Map<String, Object> detail(String type, String sessionId) {
        return repository.detail(type, sessionId);
    }
}
