package com.project.platform.service;

public interface SmsGateway {
    void send(String phone, String purpose, String challengeId);
    boolean verify(String phone, String purpose, String challengeId, String code);
}
