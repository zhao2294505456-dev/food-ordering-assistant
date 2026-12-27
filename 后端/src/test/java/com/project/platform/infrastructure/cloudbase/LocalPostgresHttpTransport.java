package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.net.http.*;
import java.sql.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import javax.net.ssl.*;

/** 测试专用：把客户端实际生成的 RPC 请求交给隔离 PostgreSQL 执行，保留真实数据库事务。 */
public final class LocalPostgresHttpTransport extends HttpClient {
    private final ObjectMapper json;
    private final String url,user,password;
    public LocalPostgresHttpTransport(ObjectMapper json,String url,String user,String password) {
        if(url==null || !url.matches("jdbc:postgresql://127\\.0\\.0\\.1:[0-9]+/campus_pg_test_[A-Za-z0-9_]+"))
            throw new IllegalArgumentException("HTTP 回归只允许本机独立测试库");
        this.json=json;this.url=url;this.user=user;this.password=password;
    }
    @SuppressWarnings("unchecked")
    public <T> HttpResponse<T> send(HttpRequest request,HttpResponse.BodyHandler<T> handler) {
        int status=200;String response;
        try {
            if(!request.headers().firstValue("Authorization").orElse("").equals("Bearer local-only-runtime-key"))
                return (HttpResponse<T>)new Response(403,"{\"code\":\"ACTION_FORBIDDEN\"}",request);
            var args=json.readTree(CloudbasePostgresHttpClientTest.body(request));
            String function=request.uri().getPath().substring(request.uri().getPath().lastIndexOf('/')+1);
            String sql=switch(function){case "campus_sql"->"SELECT public.campus_sql(?,?::jsonb)::text";
                case "campus_atomic"->"SELECT public.campus_atomic(?,?::jsonb,?::jsonb)::text";
                case "campus_phone_atomic"->"SELECT public.campus_phone_atomic(?,?::jsonb)::text";
                case "campus_http_version"->"SELECT public.campus_http_version()::text";
                default->throw new IllegalArgumentException("测试不支持此入口");};
            try(var connection=DriverManager.getConnection(url,user,password);var statement=connection.prepareStatement(sql)) {
                if(function.equals("campus_sql")){statement.setString(1,args.path("p_sql").asText());statement.setString(2,args.path("p_values").toString());}
                else if(function.equals("campus_atomic")){statement.setString(1,args.path("p_operation").asText());statement.setString(2,args.path("p_args").toString());statement.setString(3,args.path("p_extra").toString());}
                else if(function.equals("campus_phone_atomic")){statement.setString(1,args.path("p_operation").asText());statement.setString(2,args.path("p_args").toString());}
                try(var result=statement.executeQuery()){result.next();response=result.getString(1);}
            } catch(SQLException e) {
                status=400;response=json.writeValueAsString(Map.of("code","DATABASE_"+e.getSQLState()));
                // 只显示 SQL 模板和错误码，不显示绑定值、密码、token 或私有材料。
                System.err.println("Local HTTP PG: "+e.getSQLState()+"; "+(function.equals("campus_sql")?args.path("p_sql").asText():args.path("p_operation").asText()));
            }
        } catch(Exception e) {throw new IllegalStateException("本机 HTTP RPC 测试传输失败",e);}
        return (HttpResponse<T>)new Response(status,response,request);
    }
    public Optional<CookieHandler> cookieHandler(){return Optional.empty();}
    public Optional<Duration> connectTimeout(){return Optional.of(Duration.ofSeconds(15));}
    public Redirect followRedirects(){return Redirect.NEVER;}
    public Optional<ProxySelector> proxy(){return Optional.empty();}
    public SSLContext sslContext(){throw new UnsupportedOperationException();}
    public SSLParameters sslParameters(){return new SSLParameters();}
    public Optional<Authenticator> authenticator(){return Optional.empty();}
    public Version version(){return Version.HTTP_1_1;}
    public Optional<Executor> executor(){return Optional.empty();}
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r,HttpResponse.BodyHandler<T> h){throw new UnsupportedOperationException();}
    public <T> CompletableFuture<HttpResponse<T>> sendAsync(HttpRequest r,HttpResponse.BodyHandler<T> h,HttpResponse.PushPromiseHandler<T> p){throw new UnsupportedOperationException();}
    private record Response(int statusCode,String body,HttpRequest request) implements HttpResponse<String>{
        public Optional<HttpResponse<String>> previousResponse(){return Optional.empty();}
        public HttpHeaders headers(){return HttpHeaders.of(Map.of(),(a,b)->true);}
        public Optional<SSLSession> sslSession(){return Optional.empty();}
        public URI uri(){return request.uri();}
        public Version version(){return Version.HTTP_1_1;}
    }
}
