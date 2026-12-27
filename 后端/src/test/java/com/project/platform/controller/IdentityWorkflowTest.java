package com.project.platform.controller;

import com.project.platform.entity.*;
import com.project.platform.mapper.*;
import com.project.platform.config.Result;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.*;
import javax.imageio.ImageIO;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class IdentityWorkflowTest {
    JdbcTemplate db; IdentityDemoController controller; MockHttpServletRequest member,admin;
    String number=number("11010520000229001"); String front,back;
    Map<String,Object> current,material;
    java.util.List<Map<String,Object>> history;
    @BeforeEach void setup() throws Exception {
        db=mock(JdbcTemplate.class);var users=mock(UserMapper.class);var admins=mock(AdminMapper.class);
        var user=new User();user.setId(7);user.setUsername("test-member");user.setStatus("启用");when(users.selectById(7)).thenReturn(user);
        var reviewer=new Admin();reviewer.setId(8);reviewer.setUsername("test-admin");reviewer.setStatus("启用");when(admins.selectById(8)).thenReturn(reviewer);
        controller=new IdentityDemoController(db,users,admins);
        member=request(7,"test-member","USER");admin=request(8,"test-admin","ADMIN");
        front=image(1,false);back=image(2,false);
        current=new HashMap<>(Map.of("owner",7,"tail",number.substring(14),"status","PENDING"));
        material=new HashMap<>(Map.of("front_img",IdentityValidation.image(front),"back_img",IdentityValidation.image(back),"document_number",number));
        history=new ArrayList<>();
        when(db.update(anyString(),any(Object[].class))).thenReturn(1);
        when(db.queryForList(anyString(),any(Object[].class))).thenAnswer(inv->{
            String sql=inv.getArgument(0);
            if(sql.contains("FROM identity_audit"))return history;
            if(sql.contains("FROM identity_material"))return material.isEmpty()?java.util.List.of():java.util.List.of(material);
            return current.isEmpty()?java.util.List.of():java.util.List.of(current);
        });
    }
    static MockHttpServletRequest request(int id,String name,String role){var r=new MockHttpServletRequest();r.setAttribute("adminId",id);r.setAttribute("username",name);r.setAttribute("role",role);return r;}
    static String number(String first){int[] w={7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2};int sum=0;for(int i=0;i<17;i++)sum+=(first.charAt(i)-48)*w[i];return first+"10X98765432".charAt(sum%11);}
    static String image(int seed,boolean blank)throws Exception{
        var image=new BufferedImage(640,400,BufferedImage.TYPE_INT_RGB);var g=image.createGraphics();g.setColor(Color.WHITE);g.fillRect(0,0,640,400);
        if(!blank){g.setColor(Color.BLUE);g.drawString("SYNTHETIC TEST ONLY "+seed,30,40);for(int x=0;x<640;x+=30+seed){g.setColor(x%2==0?Color.BLACK:Color.GRAY);g.fillRect(x,60,12+seed,280);}}g.dispose();
        var out=new ByteArrayOutputStream();ImageIO.write(image,"png",out);return "data:image/png;base64,"+Base64.getEncoder().encodeToString(out.toByteArray());
    }
    IdentityDemoController.Review review(String status,Boolean matched,Boolean sides){return new IdentityDemoController.Review("t1",status,"请重新核对材料",matched,sides);}
    long inserts(String table){return mockingDetails(db).getInvocations().stream().filter(i->i.getMethod().getName().equals("update")&&String.valueOf(i.getArguments()[0]).startsWith("INSERT INTO "+table)).count();}
    @Test void validNumberAndLowercaseX(){assertEquals(number,IdentityValidation.number(number.toLowerCase()));assertEquals("11010519491231002X",IdentityValidation.number("11010519491231002x"));}
    @Test void rejectsDemoAndZero(){assertThrows(IllegalArgumentException.class,()->IdentityValidation.number("000000200001010001"));assertThrows(IllegalArgumentException.class,()->IdentityValidation.number("0".repeat(18)));}
    @Test void rejectsChecksum(){assertThrows(IllegalArgumentException.class,()->IdentityValidation.number(number.substring(0,17)+(number.endsWith("0")?"1":"0")));}
    @Test void rejectsBadDateAndFuture(){assertThrows(IllegalArgumentException.class,()->IdentityValidation.number(number("11010520010229001")));assertThrows(IllegalArgumentException.class,()->IdentityValidation.number(number("11010529990101001")));}
    @Test void rejectsZeroSequence(){assertThrows(IllegalArgumentException.class,()->IdentityValidation.number(number("11010520000101000")));}
    @Test void rejectsBlankImage()throws Exception{assertThrows(IllegalArgumentException.class,()->IdentityValidation.image(image(1,true)));}
    @Test void rejectsKnownDemoPicturesEvenWithValidNumber()throws Exception{
        for(String side:new String[]{"front","back"})try(var input=getClass().getResourceAsStream("/identity/"+side+"-demo.png")){
            assertNotNull(input);String data="data:image/png;base64,"+Base64.getEncoder().encodeToString(input.readAllBytes());
            var error=assertThrows(IllegalArgumentException.class,()->IdentityValidation.image(data));assertTrue(error.getMessage().contains("样张"));
        }
    }
    @Test void rejectsTooSmallImage()throws Exception{
        var out=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(100,100,BufferedImage.TYPE_INT_RGB),"png",out);
        assertThrows(IllegalArgumentException.class,()->IdentityValidation.image("data:image/png;base64,"+Base64.getEncoder().encodeToString(out.toByteArray())));
    }
    @Test void rejectsDamagedAndOversize(){assertThrows(IllegalArgumentException.class,()->IdentityValidation.image("data:image/png;base64,aGVsbG8="));assertThrows(IllegalArgumentException.class,()->IdentityValidation.image("a".repeat(2796231)));}
    @Test void rejectsSameSides(){assertThrows(IllegalArgumentException.class,()->controller.submit(new IdentityDemoController.Application(number,front,front),member));assertEquals(0,inserts("identity_audit"));}
    @Test void submissionAppendsHistory(){assertEquals("200",controller.submit(new IdentityDemoController.Application(number,front,back),member).getCode());assertEquals(1,inserts("identity_audit"));assertEquals(1,inserts("identity_review_number"));}
    @Test void missingAttestationCannotApprove(){assertThrows(IllegalArgumentException.class,()->controller.review(review("APPROVED",null,true),admin));assertEquals(0,inserts("identity_audit"));}
    @Test void missingLegacyMaterialCannotApprove(){material.clear();assertThrows(IllegalArgumentException.class,()->controller.review(review("APPROVED",true,true),admin));}
    @Test void legacyDemoNumberCannotApprove(){material.put("document_number","000000200001010001");assertThrows(IllegalArgumentException.class,()->controller.review(review("APPROVED",true,true),admin));}
    @Test void approvalAppendsAuditAndDeletesSensitiveMaterial(){assertEquals("200",controller.review(review("APPROVED",true,true),admin).getCode());assertEquals(1,inserts("identity_audit"));verify(db).update("DELETE FROM identity_material WHERE ticket=?","t1");verify(db).update("DELETE FROM identity_review_number WHERE ticket=?","t1");}
    @Test void rejectionAppendsHistory(){assertEquals("200",controller.review(review("REJECTED",false,false),admin).getCode());assertEquals(1,inserts("identity_audit"));}
    @Test void processedApplicationIsConflict(){current.put("status","APPROVED");assertEquals("409",controller.review(review("APPROVED",true,true),admin).getCode());assertEquals(0,inserts("identity_audit"));}
    @Test void regularMemberCannotReviewOrReadAdminHistory(){assertThrows(IllegalArgumentException.class,()->controller.review(review("APPROVED",true,true),member));assertThrows(IllegalArgumentException.class,()->controller.adminHistory("t1",member,new MockHttpServletResponse()));}
    @Test void ordinaryMemberCannotReadFullNumberOrDocumentImages(){
        clearInvocations(db);
        assertThrows(IllegalArgumentException.class,()->controller.material("t1",member,new MockHttpServletResponse()));
        verifyNoInteractions(db);
    }
    @Test void anonymousAndMismatchedIdentitiesCannotReadReviewStatus(){
        clearInvocations(db);
        assertThrows(IllegalArgumentException.class,()->controller.mine(new MockHttpServletRequest(),new MockHttpServletResponse()));
        assertThrows(IllegalArgumentException.class,()->controller.mine(request(7,"another-member","USER"),new MockHttpServletResponse()));
        verifyNoInteractions(db);
    }
    @Test void userCanReadOwnHistoryWithoutFullNumber(){history.add(Map.of("status","REJECTED","reason","旧原因","actor_name","test-admin"));var response=new MockHttpServletResponse();var result=(Map<?,?>)controller.mine(member,response).getData();assertEquals(history,result.get("history"));assertFalse(result.containsKey("number"));assertEquals("no-store",response.getHeader("Cache-Control"));}
    @Test void auditContainsActorButNoCompleteNumber(){controller.review(review("APPROVED",true,true),admin);var event=mockingDetails(db).getInvocations().stream().filter(i->i.getArguments().length>0&&String.valueOf(i.getArguments()[0]).startsWith("INSERT INTO identity_audit")).findFirst().orElseThrow();assertFalse(Arrays.asList(event.getArguments()).contains(number));assertTrue(Arrays.asList(event.getArguments()).contains("test-admin"));}
}
