package com.rootbridge.zhixiang.aiservioce.service;

import com.rootbridge.zhixiang.aiservioce.repository.DashboardRepository;
import org.springframework.stereotype.Service;

import java.util.Map;

/** 工作台运营统计服务 */
@Service
public class DashboardService {

    private final DashboardRepository repository;

    public DashboardService(DashboardRepository repository) {
        this.repository = repository;
    }

    public Map<String, Object> overview() {
        return repository.overview();
    }
}
