package com.project.platform.service;

import org.springframework.stereotype.Component;

/** 未连接适配器：事件已在本地事务内保存，此处不发送、不伪装投递成功。 */
@Component
public final class LocalGroupIntegrationAdapter implements GroupIntegrationAdapter {
    @Override public void afterCommittedChange(String groupId, String action) {
        // 有真实对接契约后由团队替换；当前无外部服务调用。
    }
}
