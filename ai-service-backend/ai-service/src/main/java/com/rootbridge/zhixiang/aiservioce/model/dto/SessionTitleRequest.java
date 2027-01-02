package com.rootbridge.zhixiang.aiservioce.model.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 会话新建 / 重命名请求体 */
@JsonIgnoreProperties(ignoreUnknown = true)
public class SessionTitleRequest {

    public String title;
}
