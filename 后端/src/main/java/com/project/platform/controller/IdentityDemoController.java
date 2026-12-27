package com.project.platform.controller;

import com.project.platform.config.Result;
import com.project.platform.mapper.UserMapper;
import com.project.platform.mapper.AdminMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
public class IdentityDemoController {
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.project.platform.infrastructure.cloudbase.CloudbaseAtomicOperations cloudbaseAtomic;
    @org.springframework.beans.factory.annotation.Value("${campus.database.postgresql:false}")
    private boolean postgres;
    private final JdbcTemplate db;
    private final UserMapper users;
    private final AdminMapper admins;
    public IdentityDemoController(JdbcTemplate db, UserMapper users, AdminMapper admins) {
        this.db=db; this.users=users; this.admins=admins;
    }
    public record Application(String number,String front,String back) {}
    public record Review(String ticket,String status,String reason,Boolean numberMatched,Boolean frontBackChecked) {}
    @GetMapping("/member/identity-demo")
    public Result mine(HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        int owner=userId(request);
        var rows=db.queryForList("SELECT status,tail,reason FROM identity_demo WHERE owner=?",owner);
        Map<String,Object> result=new LinkedHashMap<>(rows.isEmpty()?Map.of("status","NONE"):rows.get(0));
        result.put("history",history(owner));
        return Result.success(result);
    }
    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/member/identity-demo")
    public Result submit(@RequestBody Application body,HttpServletRequest request) {
        int owner=userId(request);
        String number=IdentityValidation.number(body.number());
        byte[] front=IdentityValidation.image(body.front()),back=IdentityValidation.image(body.back());
        IdentityValidation.pair(front,back);
        String ticket=UUID.randomUUID().toString(), tail=number.substring(14);
        if(cloudbaseAtomic!=null) {
            var payload=Map.of("ticket",ticket,"tail",tail,"number",number,"front",Base64.getEncoder().encodeToString(front),"back",Base64.getEncoder().encodeToString(back));
            return cloudbaseResult(cloudbaseAtomic.call("IdentityDemoController.submit",List.of(owner,payload),Map.of()));
        }
        int changed=db.update("UPDATE identity_demo SET status='PENDING',ticket=?,tail=?,reason='' WHERE owner=? AND status='REJECTED'",ticket,tail,owner);
        if(changed==0){
            try{db.update("INSERT INTO identity_demo(owner,ticket,tail,status,reason) VALUES(?,?,?,'PENDING','')",owner,ticket,tail);}
            catch(DuplicateKeyException e){throw new IllegalArgumentException("申请状态已变化，请刷新");}
        }
        db.update("INSERT INTO identity_material(ticket,front_img,back_img) VALUES(?,?,?)",ticket,front,back);
        db.update("INSERT INTO identity_review_number(ticket,document_number) VALUES(?,?)",ticket,number);
        var user=users.selectById(owner);
        audit(owner,ticket,tail,"SUBMITTED","PENDING","提交身份材料",owner,"USER",user.getUsername());
        return Result.success("已提交");
    }
    @GetMapping("/platform/identity-demo")
    public Result list(HttpServletRequest request){
        admin(request);
        return Result.success(db.queryForList("SELECT owner,ticket,tail FROM identity_demo WHERE status='PENDING' ORDER BY owner"));
    }
    @GetMapping("/platform/identity-demo/overview")
    public Result overview(HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response){
        admin(request);
        response.setHeader("Cache-Control","no-store");
        return Result.success(db.queryForList(postgres ? "SELECT a.owner,a.ticket,a.tail,a.status,a.reason,u.nickname AS name FROM identity_demo a LEFT JOIN \"user\" u ON u.id=a.owner ORDER BY a.owner" : "SELECT a.owner,a.ticket,a.tail,a.status,a.reason,u.nickname AS name FROM identity_demo a LEFT JOIN `user` u ON u.id=a.owner ORDER BY a.owner"));
    }
    @GetMapping("/platform/identity-demo/{ticket}/material")
    public Result material(@PathVariable String ticket,HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response){
        admin(request);
        response.setHeader("Cache-Control","no-store");
        var rows=db.query("SELECT m.front_img,m.back_img,n.document_number FROM identity_demo a LEFT JOIN identity_material m ON m.ticket=a.ticket LEFT JOIN identity_review_number n ON n.ticket=a.ticket WHERE a.ticket=? AND a.status='PENDING'",
            (rs,i)->{
                byte[] front=rs.getBytes(1);
                if(front==null)return Map.of("legacy",true);
                String prefix="data:image/jpeg;base64,";
                String documentNumber=rs.getString(3);
                Map<String,String> material=new LinkedHashMap<>();
                material.put("front",prefix+Base64.getEncoder().encodeToString(front));
                material.put("back",prefix+Base64.getEncoder().encodeToString(rs.getBytes(2)));
                if(documentNumber!=null) material.put("number",documentNumber);
                return material;
            },ticket);
        return rows.isEmpty()?Result.error("409","申请已处理，请刷新列表"):Result.success(rows.get(0));
    }
    @GetMapping("/platform/identity-demo/{ticket}/history")
    public Result adminHistory(@PathVariable String ticket,HttpServletRequest request,jakarta.servlet.http.HttpServletResponse response) {
        admin(request); response.setHeader("Cache-Control","no-store");
        var owners=db.queryForList("SELECT owner FROM identity_demo WHERE ticket=?",ticket);
        if(owners.isEmpty()) return Result.error("409","申请已变化，请刷新列表");
        return Result.success(history(((Number)owners.get(0).get("owner")).intValue()));
    }
    @org.springframework.transaction.annotation.Transactional
    @PostMapping("/platform/identity-demo")
    public Result review(@RequestBody Review body,HttpServletRequest request){
        var operator=admin(request);
        if(!"APPROVED".equals(body.status()) && !"REJECTED".equals(body.status())) throw new IllegalArgumentException("审核状态无效");
        String reason="APPROVED".equals(body.status())?"":Objects.toString(body.reason(),"").trim();
        if("REJECTED".equals(body.status()) && (reason.isBlank() || reason.length()>100)) throw new IllegalArgumentException("请提供退回原因（最多100字）");
        if(cloudbaseAtomic!=null) {
            var applications=db.queryForList("SELECT owner,tail,status FROM identity_demo WHERE ticket=?",body.ticket());
            if(applications.isEmpty() || !"PENDING".equals(applications.get(0).get("status"))) return Result.error("409","该申请已处理，请刷新列表");
            Map<String,Object> payload=new LinkedHashMap<>();
            payload.put("ticket",body.ticket());payload.put("status",body.status());payload.put("reason",reason);
            payload.put("numberMatched",Boolean.TRUE.equals(body.numberMatched()));payload.put("frontBackChecked",Boolean.TRUE.equals(body.frontBackChecked()));
            if("APPROVED".equals(body.status())) {
                if(!Boolean.TRUE.equals(body.numberMatched()) || !Boolean.TRUE.equals(body.frontBackChecked()))
                    throw new IllegalArgumentException("请查看材料并确认号码一致、正反面清晰完整后再通过");
                var materials=db.queryForList("SELECT m.front_img,m.back_img,n.document_number FROM identity_material m JOIN identity_review_number n ON n.ticket=m.ticket WHERE m.ticket=?",body.ticket());
                if(materials.isEmpty()) throw new IllegalArgumentException("旧申请缺少完整材料，请退回后重新提交");
                var material=materials.get(0);
                String documentNumber=IdentityValidation.number((String)material.get("document_number"));
                byte[] front=(byte[])material.get("front_img"),back=(byte[])material.get("back_img");
                IdentityValidation.storedPair(front,back);
                payload.put("frontHash",materialHash(front));payload.put("backHash",materialHash(back));
                payload.put("numberHash",materialHash(documentNumber.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            }
            return cloudbaseResult(cloudbaseAtomic.call("IdentityDemoController.review",List.of(operator.getId(),payload),Map.of()));
        }
        var applications=db.queryForList("SELECT owner,tail,status FROM identity_demo WHERE ticket=? FOR UPDATE",body.ticket());
        if(applications.isEmpty() || !"PENDING".equals(applications.get(0).get("status"))) return Result.error("409","该申请已处理，请刷新列表");
        if("APPROVED".equals(body.status())) {
            if(!Boolean.TRUE.equals(body.numberMatched()) || !Boolean.TRUE.equals(body.frontBackChecked()))
                throw new IllegalArgumentException("请查看材料并确认号码一致、正反面清晰完整后再通过");
            var materials=db.queryForList("SELECT m.front_img,m.back_img,n.document_number FROM identity_material m JOIN identity_review_number n ON n.ticket=m.ticket WHERE m.ticket=?",body.ticket());
            if(materials.isEmpty()) throw new IllegalArgumentException("旧申请缺少完整材料，请退回后重新提交");
            var material=materials.get(0);
            IdentityValidation.number((String)material.get("document_number"));
            IdentityValidation.storedPair((byte[])material.get("front_img"),(byte[])material.get("back_img"));
        }
        if(db.update("UPDATE identity_demo SET status=?,reason=? WHERE ticket=? AND status='PENDING'",body.status(),reason,body.ticket())!=1)
            return Result.error("409","该申请已由其他管理员处理，列表已刷新");
        var application=applications.get(0);
        audit(((Number)application.get("owner")).intValue(),body.ticket(),(String)application.get("tail"),body.status(),body.status(),
            "APPROVED".equals(body.status())?"管理员确认号码与照片一致、正反面清晰完整；仅代表材料人工审核通过":reason,
            operator.getId(),"ADMIN",operator.getUsername());
        db.update("DELETE FROM identity_material WHERE ticket=?",body.ticket());
        db.update("DELETE FROM identity_review_number WHERE ticket=?",body.ticket());
        return Result.success("已审核");
    }
    private List<Map<String,Object>> history(int owner) {
        return db.queryForList("SELECT id,ticket,tail,action,status,reason,actor_id,actor_role,actor_name,created_at FROM identity_audit WHERE owner=? ORDER BY id",owner);
    }
    private Result cloudbaseResult(com.fasterxml.jackson.databind.JsonNode node) {
        if(!"200".equals(node.path("code").asText())) return Result.error(node.path("code").asText("422"),node.path("msg").asText("操作未完成"));
        return Result.success(node.path("data").asText());
    }
    private String materialHash(byte[] value) {
        try { return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value)); }
        catch(java.security.NoSuchAlgorithmException error) { throw new IllegalStateException("材料校验不可用",error); }
    }
    private void audit(int owner,String ticket,String tail,String action,String status,String reason,int actor,String role,String name) {
        db.update("INSERT INTO identity_audit(owner,ticket,tail,action,status,reason,actor_id,actor_role,actor_name) VALUES(?,?,?,?,?,?,?,?,?)",
            owner,ticket,tail,action,status,reason,actor,role,name);
    }
    @ExceptionHandler(IllegalArgumentException.class)
    public Result invalid(IllegalArgumentException e){return Result.error("422",e.getMessage());}

    private Integer userId(HttpServletRequest request) {
        Integer id = (Integer) request.getAttribute("adminId"); var user = id == null ? null : users.selectById(id);
        if (!"USER".equals(request.getAttribute("role")) || user == null || !user.getUsername().equals(request.getAttribute("username")) || "禁用".equals(user.getStatus())) throw new IllegalArgumentException("请使用有效用户账号登录");
        return id;
    }
    private com.project.platform.entity.Admin admin(HttpServletRequest request) {
        Integer id = (Integer) request.getAttribute("adminId"); var admin = id == null ? null : admins.selectById(id);
        if (!"ADMIN".equals(request.getAttribute("role")) || admin == null || !admin.getUsername().equals(request.getAttribute("username")) || "禁用".equals(admin.getStatus())) throw new IllegalArgumentException("仅平台管理员可以审核认证，请重新登录管理端");
        return admin;
    }
}
