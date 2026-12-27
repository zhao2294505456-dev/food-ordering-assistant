package com.project.platform.controller;

import com.project.platform.config.JwtUtil;
import com.project.platform.config.Result;
import com.project.platform.mapper.AdminMapper;
import com.project.platform.mapper.UserMapper;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import javax.imageio.ImageIO;
import java.io.ByteArrayOutputStream;
import java.util.UUID;

/** 云端公开头像存数据库，避免容器重建丢文件；私有收款码/账单仍走原成员鉴权接口。 */
@RestController
@Profile("cloudbase")
@RequestMapping("/files")
public class CloudFilesController {
    private final JdbcTemplate db;
    private final JwtUtil jwt;
    private final UserMapper users;
    private final AdminMapper admins;
    public CloudFilesController(JdbcTemplate db, JwtUtil jwt, UserMapper users, AdminMapper admins) {
        this.db=db; this.jwt=jwt; this.users=users; this.admins=admins;
    }
    @PostMapping("/upload")
    public Result upload(@RequestParam("file") MultipartFile file, @RequestHeader(value="token", defaultValue="") String token) throws Exception {
        var claims=jwt.parseToken(token);
        if (claims==null) return Result.error("401", "请先登录");
        Integer actor=claims.get("adminId", Integer.class); String role=claims.get("role", String.class);
        boolean valid=false;
        if ("USER".equals(role)) {
            var user=users.selectById(actor);
            valid=user!=null && !"禁用".equals(user.getStatus()) && user.getUsername().equals(claims.get("username"));
        } else if ("ADMIN".equals(role)) {
            var admin=admins.selectById(actor);
            valid=admin!=null && !"禁用".equals(admin.getStatus()) && admin.getUsername().equals(claims.get("username"));
        }
        if (!valid) return Result.error("403", "账号无权上传头像");
        if (file.isEmpty() || file.getSize()>2*1024*1024) return Result.error("422", "头像需为2MB以内的PNG或JPG");
        try(var input=ImageIO.createImageInputStream(file.getInputStream())) {
            var readers=ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return Result.error("422", "头像需为PNG或JPG");
            var reader=readers.next();
            try {
                reader.setInput(input);
                if (!reader.getFormatName().matches("(?i)png|jpe?g") || (long)reader.getWidth(0)*reader.getHeight(0)>4_000_000)
                    return Result.error("422", "头像需为PNG或JPG，且不超过400万像素");
                var output=new ByteArrayOutputStream(); ImageIO.write(reader.read(0),"png",output);
                if (output.size()>4*1024*1024) return Result.error("422", "头像处理后过大，请缩小图片");
                String id=UUID.randomUUID()+".png";
                db.update("INSERT INTO campus_uploaded_file(id,owner_id,owner_role,image_png) VALUES(?,?,?,?)",id,actor,role,output.toByteArray());
                return Result.success("/api/files/download/"+id);
            } finally { reader.dispose(); }
        }
    }
    @GetMapping("/download/{id}")
    public ResponseEntity<byte[]> download(@PathVariable String id) {
        if (!id.matches("[0-9a-f-]{36}\\.png")) return ResponseEntity.notFound().build();
        var rows=db.query("SELECT image_png FROM campus_uploaded_file WHERE id=?",(rs,n)->rs.getBytes(1),id);
        if(rows.isEmpty()) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().contentType(MediaType.IMAGE_PNG)
            .header("X-Content-Type-Options","nosniff").cacheControl(CacheControl.noCache()).body(rows.get(0));
    }
}
