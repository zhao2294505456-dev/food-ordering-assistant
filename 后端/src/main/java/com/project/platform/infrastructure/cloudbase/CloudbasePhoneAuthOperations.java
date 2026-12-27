package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.project.platform.config.*;
import com.project.platform.service.*;
import com.project.platform.vo.LoginVO;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** 真实短信保持原PNVS通道；共享PG使用短事务租约，不在HTTP请求间伪造JDBC事务。 */
@Component
@Profile("cloudbase-http")
public class CloudbasePhoneAuthOperations {
    private final CloudbasePostgresHttpClient db;
    private final ObjectMapper json;
    private final SmsGateway gateway;
    private final SmsAuthProperties config;
    private final JwtUtil jwt;
    public CloudbasePhoneAuthOperations(CloudbasePostgresHttpClient db,ObjectMapper json,SmsGateway gateway,SmsAuthProperties config,JwtUtil jwt) {
        this.db=db;this.json=json;this.gateway=gateway;this.config=config;this.jwt=jwt;
    }
    public PhoneAuthService.Sent send(String phone,Integer actor,String ip) {
        requireReal();String id=UUID.randomUUID().toString(),lease=UUID.randomUUID().toString();
        ObjectNode args=args(phone,actor,id,lease);args.put("ipHash",hash(ip));args.put("dailyLimit",Math.max(1,config.getDailyLimit()));
        checked("send_prepare",args);
        try { gateway.send(phone,actor==null?"LOGIN":"BIND",id); }
        catch(RuntimeException error) {
            args.put("success",false);raw("send_finish",args);throw error;
        }
        args.put("success",true);checked("send_finish",args);
        return new PhoneAuthService.Sent(id,60,300,"aliyun",null);
    }
    public LoginVO verifyAndLogin(String phone,String id,String code,Integer actor,String nickname) {
        requireReal();
        if(code==null||!code.matches("[0-9]{6}"))throw new IllegalArgumentException("请输入6位短信验证码");
        if(id==null||!id.matches("[a-f0-9-]{36}"))throw new IllegalArgumentException("请先获取验证码");
        ObjectNode args=args(phone,actor,id,UUID.randomUUID().toString());checked("verify_prepare",args);
        boolean passed;
        try { passed=gateway.verify(phone,actor==null?"LOGIN":"BIND",id,code); }
        catch(RuntimeException error) {
            args.put("success",false);raw("verify_finish",args);throw error;
        }
        args.put("success",passed);
        if(passed) {
            args.put("username","p_"+UUID.randomUUID().toString().replace("-","").substring(0,18));
            args.put("passwordHash",PasswordHashes.encode(UUID.randomUUID().toString()));
            args.put("nickname",nickname==null||nickname.isBlank()?"拼单同学"+phone.substring(7):nickname);
        }
        JsonNode user=checked("verify_finish",args);
        LoginVO result=new LoginVO();result.setId(user.path("id").intValue());result.setUsername(user.path("username").asText());
        result.setNickname(user.path("nickname").asText());result.setAvatarUrl(user.path("avatarUrl").isNull()?null:user.path("avatarUrl").asText());
        result.setPhoneVerified(true);result.setMobile(phone.substring(0,3)+"****"+phone.substring(7));
        result.setToken(jwt.generateToken(result.getId(),result.getUsername()));return result;
    }
    private ObjectNode args(String phone,Integer actor,String id,String lease) {
        ObjectNode args=json.createObjectNode();args.put("phone",phone);args.put("actor",actor);args.put("id",id);args.put("lease",lease);return args;
    }
    private JsonNode raw(String operation,ObjectNode args) {return db.callFunction("campus_phone_atomic",Map.of("p_operation",operation,"p_args",args));}
    private JsonNode checked(String operation,ObjectNode args) {
        JsonNode result=raw(operation,args);
        if(result.hasNonNull("businessError"))throw new IllegalArgumentException(result.path("businessError").asText());
        if(!result.has("data"))throw new IllegalStateException("短信数据库操作返回格式无效");return result.get("data");
    }
    private void requireReal(){if(!config.isAliyunMode())throw new IllegalArgumentException("短信验证码服务尚未配置，请联系项目管理员");}
    private static String hash(String value) {
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest((value==null?"unknown":value).getBytes(StandardCharsets.UTF_8)));}
        catch(Exception error){throw new IllegalStateException("无法初始化短信限流摘要");}
    }
}
