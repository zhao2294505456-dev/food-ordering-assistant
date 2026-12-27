package com.project.platform.controller;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.*;
import java.security.MessageDigest;
import java.time.*;
import java.time.format.*;
import java.util.*;
import javax.imageio.ImageIO;

/** 本地材料检查，不代替证件真伪或人证一致性核验。 */
public final class IdentityValidation {
    private IdentityValidation() {}
    private static final int[] WEIGHTS={7,9,10,5,8,4,2,1,6,3,7,9,10,5,8,4,2};
    private static final Set<String> DEMO_IMAGES=Set.of(
        "98cb48f2dbaed43573d2eb9c99a2da348fabf773fe46d920d6320d0eff4a0587",
        "eb8d5dd65505d7711535ba9e4f2028f43afd2cc1037a57c7155ffa0b90c752a0");
    public static String number(String value) {
        String number=Objects.toString(value,"").trim().toUpperCase(Locale.ROOT);
        if(!number.matches("[1-9][0-9]{16}[0-9X]") || number.substring(14,17).equals("000"))
            throw new IllegalArgumentException("请填写本人18位身份证号码，演示号码不可提交");
        try {
            var birth=LocalDate.parse(number.substring(6,14),DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT));
            if(birth.isAfter(LocalDate.now(ZoneId.of("Asia/Shanghai"))) || birth.getYear()<1800) throw new DateTimeException("date");
        } catch(DateTimeException e) { throw new IllegalArgumentException("身份证出生日期无效，请核对号码"); }
        int sum=0; for(int i=0;i<17;i++) sum+=(number.charAt(i)-'0')*WEIGHTS[i];
        if(number.charAt(17)!="10X98765432".charAt(sum%11)) throw new IllegalArgumentException("身份证校验码不正确，请核对号码");
        return number;
    }
    public static byte[] image(String data) {
        if(data==null || data.length()>2796230) throw new IllegalArgumentException("请上传2MB以内的JPG或PNG图片");
        String png="data:image/png;base64,", jpeg="data:image/jpeg;base64,";
        String prefix=data.startsWith(png)?png:data.startsWith(jpeg)?jpeg:null;
        if(prefix==null) throw new IllegalArgumentException("请选择JPG或PNG图片");
        byte[] raw;
        try { raw=Base64.getDecoder().decode(data.substring(prefix.length())); }
        catch(IllegalArgumentException e) { throw new IllegalArgumentException("图片编码无效，请重新选择"); }
        if(raw.length>2097152 || raw.length==0) throw new IllegalArgumentException("请上传2MB以内的图片");
        if(DEMO_IMAGES.contains(hash(raw))) throw new IllegalArgumentException("演示样张不可用于身份材料审核，请上传本人证件");
        return decode(raw,prefix.equals(png)?"png":"jpeg");
    }
    public static void storedPair(byte[] front,byte[] back) {
        if(front==null || back==null) throw new IllegalArgumentException("旧申请材料不完整，请退回并要求重新提交");
        pair(decode(front,null),decode(back,null));
    }
    public static void pair(byte[] front,byte[] back) {
        if(Arrays.equals(front,back)) throw new IllegalArgumentException("正反面不能使用同一张图片，请分别上传");
    }
    private static byte[] decode(byte[] raw,String expected) {
        try(var input=ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
            var readers=ImageIO.getImageReaders(input);
            if(!readers.hasNext()) throw new IllegalArgumentException("无法读取图片，请重新上传");
            var reader=readers.next();
            try {
                reader.setInput(input); String format=reader.getFormatName().toLowerCase(Locale.ROOT);
                int width=reader.getWidth(0),height=reader.getHeight(0);
                if(!Set.of("png","jpeg").contains(format) || (expected!=null && !expected.equals(format))) throw new IllegalArgumentException("图片内容与格式不符");
                if((long)width*height>20000000 || Math.max(width,height)<600 || Math.min(width,height)<350)
                    throw new IllegalArgumentException("请上传至少600×350像素、总像素不超过2000万的清晰证件照片");
                var param=reader.getDefaultReadParam(); int step=Math.max(1,(Math.max(width,height)+1599)/1600);
                param.setSourceSubsampling(step,step,0,0); var source=reader.read(0,param);
                var rgb=new BufferedImage(source.getWidth(),source.getHeight(),BufferedImage.TYPE_INT_RGB);
                var graphics=rgb.createGraphics();
                try { graphics.setColor(Color.WHITE); graphics.fillRect(0,0,rgb.getWidth(),rgb.getHeight()); graphics.drawImage(source,0,0,null); }
                finally { graphics.dispose(); }
                double sum=0,squares=0; int count=0;
                for(int y=0;y<rgb.getHeight();y+=4) for(int x=0;x<rgb.getWidth();x+=4) {
                    int pixel=rgb.getRGB(x,y); double gray=(((pixel>>16)&255)+((pixel>>8)&255)+(pixel&255))/3.0;
                    sum+=gray; squares+=gray*gray; count++;
                }
                if(squares/count-Math.pow(sum/count,2)<25) throw new IllegalArgumentException("图片接近空白，请上传清晰的证件照片");
                try(var output=new ByteArrayOutputStream()) { ImageIO.write(rgb,"jpeg",output); return output.toByteArray(); }
            } finally { reader.dispose(); }
        } catch(IOException e) { throw new IllegalArgumentException("图片损坏，请重新上传"); }
    }
    private static String hash(byte[] data) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)); }
        catch(java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}
