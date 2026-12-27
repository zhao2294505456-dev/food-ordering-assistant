package com.project.platform.service;

/** 跨成员接口隔离边界：当前实现不连接地图、私信或通知服务。 */
public interface GroupIntegrationAdapter {
    void afterCommittedChange(String groupId, String action);
}
