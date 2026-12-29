---
title: 内容安全大模型接口说明
author: 产品研发部
date: 2026-12-27
language: zh
tags: [内容安全, 接口, 示例]
---

# 内容安全大模型接口说明

> 本文档为 `doc_extractor` 的演示样例，展示 Markdown 各类结构化元素的提取效果。

## 一、审核接口

同步审核接口用于对用户输入与模型输出进行实时检测。

- 请求方式：POST
- 鉴权方式：应用标识 + 签名 + 时间戳
- 建议超时：500 毫秒

### 请求参数

| 参数 | 类型 | 必填 | 说明 |
| --- | --- | --- | --- |
| scene | string | 是 | 业务场景编码 |
| content | string | 是 | 待审核内容 |
| context | array | 否 | 最近会话上下文 |

### 示例

```java
AuditRequest req = AuditRequest.builder()
    .scene("customer_service_output")
    .content(replyText)
    .build();
AuditResponse resp = auditClient.check(req);
```

![接口流程图](./architecture.png)

---

## 二、处置策略

高危内容直接阻断并留存证据，中低危内容按场景配置转人工或打标放行。
