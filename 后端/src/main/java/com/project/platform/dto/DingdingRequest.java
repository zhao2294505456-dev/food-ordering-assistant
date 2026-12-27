package com.project.platform.dto;

import java.util.List;

public final class DingdingRequest {
    private DingdingRequest() {}
    public record Chat(String message, String groupId, List<AssistantRequest.Turn> history) {}
}
