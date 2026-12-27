package com.project.platform.config;

import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.plugin.*;
import org.apache.ibatis.reflection.SystemMetaObject;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import java.sql.Connection;

/** 只转换既有 SQL 的标识符引号；方言差异在 mapper 的 databaseId 分支显式处理。 */
@Component
@Profile("postgres")
@Intercepts(@Signature(type = StatementHandler.class, method = "prepare", args = {Connection.class, Integer.class}))
public class PostgresIdentifierInterceptor implements Interceptor {
    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        StatementHandler handler = (StatementHandler) invocation.getTarget();
        String sql = handler.getBoundSql().getSql();
        SystemMetaObject.forObject(handler.getBoundSql()).setValue("sql", sql.replace('`', '"'));
        return invocation.proceed();
    }
}
