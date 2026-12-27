package com.project.platform.controller;

import com.project.platform.entity.*;
import com.project.platform.mapper.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.core.io.ClassPathResource;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 可选的独立MySQL测试：仅连接本机13306，在新建的测试库执行，不使用业务数据库。 */
class IdentityMysqlTest {
    public static void main(String[] args)throws Exception { new IdentityMysqlTest().migrationAndReviewTransactions(); }
    @Test @EnabledIfEnvironmentVariable(named="MEMBER7_MYSQL_TEST",matches="1")
    void migrationAndReviewTransactions()throws Exception {
        String database="member7_identity_test_"+Long.toUnsignedString(System.nanoTime());
        String base="jdbc:mysql://127.0.0.1:13306/";
        var root=new DriverManagerDataSource(base+"?useSSL=false&serverTimezone=Asia/Shanghai","root","");
        new JdbcTemplate(root).execute("CREATE DATABASE "+database+" CHARACTER SET utf8mb4");
        var ds=new DriverManagerDataSource(base+database+"?useSSL=false&serverTimezone=Asia/Shanghai","root","");
        var db=new JdbcTemplate(ds); var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.execute("CREATE TABLE identity_demo(owner INT PRIMARY KEY,ticket CHAR(36) NOT NULL UNIQUE,tail CHAR(4) NOT NULL,status VARCHAR(10) NOT NULL,reason VARCHAR(100) NOT NULL DEFAULT '') ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        db.update("INSERT INTO identity_demo VALUES(77,'old-ticket','0001','REJECTED','legacy reason')");
        for(int i=0;i<2;i++)try(var connection=ds.getConnection()){ScriptUtils.executeSqlScript(connection,new ClassPathResource("db/identity-demo.sql"));}
        assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM identity_audit WHERE owner=77",Integer.class));
        assertTrue(db.queryForObject("SELECT reason FROM identity_audit WHERE owner=77",String.class).contains("legacy reason"));
        System.out.println("PASS MySQL: old-state migration is idempotent and retains reason");
        var users=mock(UserMapper.class);var admins=mock(AdminMapper.class);
        for(int id:new int[]{7,10,11}){var user=new User();user.setId(id);user.setUsername("synthetic-"+id);user.setStatus("启用");when(users.selectById(id)).thenReturn(user);}
        var admin=new Admin();admin.setId(8);admin.setUsername("synthetic-admin");admin.setStatus("启用");when(admins.selectById(8)).thenReturn(admin);
        var controller=new IdentityDemoController(db,users,admins);
        var member=IdentityWorkflowTest.request(7,"synthetic-7","USER");var reviewer=IdentityWorkflowTest.request(8,"synthetic-admin","ADMIN");
        var application=new IdentityDemoController.Application(IdentityWorkflowTest.number("11010520000229001"),IdentityWorkflowTest.image(1,false),IdentityWorkflowTest.image(2,false));
        tx.execute(status->controller.submit(application,member));
        String first=db.queryForObject("SELECT ticket FROM identity_demo WHERE owner=7",String.class);
        tx.execute(status->controller.review(new IdentityDemoController.Review(first,"REJECTED","please resubmit",false,false),reviewer));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM identity_review_number",Integer.class));
        tx.execute(status->controller.submit(application,member));
        String next=db.queryForObject("SELECT ticket FROM identity_demo WHERE owner=7",String.class);
        assertNotEquals(first,next);assertEquals(3,db.queryForObject("SELECT COUNT(*) FROM identity_audit WHERE owner=7",Integer.class));
        assertEquals("please resubmit",db.queryForObject("SELECT reason FROM identity_audit WHERE ticket=? AND action='REJECTED'",String.class,first));
        System.out.println("PASS MySQL: reject and resubmit retain all three history events");
        assertThrows(IllegalArgumentException.class,()->tx.execute(status->controller.review(new IdentityDemoController.Review(next,"APPROVED","",false,true),reviewer)));
        assertEquals("PENDING",db.queryForObject("SELECT status FROM identity_demo WHERE owner=7",String.class));
        tx.execute(status->controller.review(new IdentityDemoController.Review(next,"APPROVED","",true,true),reviewer));
        assertEquals(4,db.queryForObject("SELECT COUNT(*) FROM identity_audit WHERE owner=7",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM identity_material",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM identity_review_number",Integer.class));
        assertEquals("409",tx.execute(status->controller.review(new IdentityDemoController.Review(next,"APPROVED","",true,true),reviewer)).getCode());
        System.out.println("PASS MySQL: approval keeps audit, deletes sensitive material, rejects duplicate review");
        db.execute("CREATE TRIGGER fail_audit_test BEFORE INSERT ON identity_audit FOR EACH ROW BEGIN IF NEW.owner=10 THEN SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='synthetic rollback test'; END IF; END");
        var failing=IdentityWorkflowTest.request(10,"synthetic-10","USER");
        assertThrows(RuntimeException.class,()->tx.execute(status->controller.submit(application,failing)));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM identity_demo WHERE owner=10",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM identity_material",Integer.class));
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM identity_review_number",Integer.class));
        System.out.println("PASS MySQL: audit failure rolls back application, photos and full number");
        var concurrent=IdentityWorkflowTest.request(11,"synthetic-11","USER");tx.execute(status->controller.submit(application,concurrent));
        String ticket=db.queryForObject("SELECT ticket FROM identity_demo WHERE owner=11",String.class);
        var pool=Executors.newFixedThreadPool(2);
        try{
            Callable<String> call=()->tx.execute(status->controller.review(new IdentityDemoController.Review(ticket,"APPROVED","",true,true),reviewer)).getCode();
            var a=pool.submit(call);var b=pool.submit(call);
            assertEquals(Set.of("200","409"),new HashSet<>(java.util.List.of(a.get(20,TimeUnit.SECONDS),b.get(20,TimeUnit.SECONDS))));
            assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM identity_audit WHERE owner=11 AND action='APPROVED'",Integer.class));
        }finally{pool.shutdownNow();}
        System.out.println("PASS MySQL: concurrent reviewers produce one decision and one audit event");
        System.out.println("Independent synthetic database: "+database);
    }
}
