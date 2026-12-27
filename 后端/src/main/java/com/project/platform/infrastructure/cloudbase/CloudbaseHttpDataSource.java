package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.datasource.AbstractDataSource;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 供已有 MyBatis/JdbcTemplate 单语句查询使用的 HTTP 适配器。
 * 严禁把 JDBC 事务降级为多个 HTTP 自动提交：setAutoCommit(false) 必须失败。
 * 业务事务由 CloudbaseAtomicAspect 分派到一次数据库函数调用。
 */
public final class CloudbaseHttpDataSource extends AbstractDataSource {
    private final CloudbasePostgresHttpClient client;
    private final ObjectMapper json;

    public CloudbaseHttpDataSource(CloudbasePostgresHttpClient client, ObjectMapper json) {
        this.client = client;
        this.json = json;
    }

    @Override public Connection getConnection() { return proxy(Connection.class, new ConnectionHandler()); }
    @Override public Connection getConnection(String username, String password) throws SQLException {
        throw new SQLFeatureNotSupportedException("HTTP 数据源通过服务端 API Key 访问");
    }

    private final class ConnectionHandler implements InvocationHandler {
        boolean closed;
        @Override public Object invoke(Object self, Method method, Object[] input) throws Throwable {
            Object[] a = input == null ? new Object[0] : input;
            return switch (method.getName()) {
                case "prepareStatement" -> {
                    List<String> keys = a.length > 1 && a[1] instanceof String[] columns ? Arrays.asList(columns) : List.of("id");
                    boolean generated = a.length > 1 && (a[1] instanceof String[] || Objects.equals(a[1], Statement.RETURN_GENERATED_KEYS));
                    yield proxy(PreparedStatement.class, new StatementHandler((Connection) self, (String) a[0], generated, keys));
                }
                case "createStatement" -> proxy(Statement.class, new StatementHandler((Connection) self, null, false, List.of()));
                case "getMetaData" -> proxy(DatabaseMetaData.class, (p, m, args) -> switch (m.getName()) {
                    case "getDatabaseProductName" -> "PostgreSQL";
                    case "getDatabaseProductVersion" -> "17";
                    case "getDriverName" -> "CloudBase HTTP single-statement adapter";
                    case "getDriverVersion" -> "1";
                    case "getDatabaseMajorVersion" -> 17;
                    case "getConnection" -> self;
                    case "supportsTransactions" -> false;
                    case "getSQLStateType" -> DatabaseMetaData.sqlStateSQL;
                    default -> basic(p, m, args);
                });
                case "getAutoCommit" -> true;
                case "setAutoCommit" -> {
                    if (!Boolean.TRUE.equals(a[0])) throw new SQLFeatureNotSupportedException("共享库事务必须调用业务 RPC，不能拆为 HTTP 自动提交");
                    yield null;
                }
                case "commit", "rollback", "setSavepoint", "releaseSavepoint" -> throw new SQLFeatureNotSupportedException("共享库事务必须调用业务 RPC");
                case "getTransactionIsolation" -> Connection.TRANSACTION_READ_COMMITTED;
                case "setTransactionIsolation", "setReadOnly", "clearWarnings", "setSchema", "setCatalog", "setNetworkTimeout" -> null;
                case "getSchema" -> "public";
                case "isReadOnly" -> false;
                case "isValid" -> !closed;
                case "close", "abort" -> { closed = true; yield null; }
                case "isClosed" -> closed;
                default -> basic(self, method, a);
            };
        }
    }

    private final class StatementHandler implements InvocationHandler {
        final Connection connection;
        final String template;
        final boolean generated;
        final List<String> keyColumns;
        final Map<Integer, Binding> bindings = new TreeMap<>();
        ResultSet result;
        ResultSet keys = rows(List.of(), List.of());
        int count = -1;
        boolean closed;

        StatementHandler(Connection connection, String template, boolean generated, List<String> keyColumns) {
            this.connection = connection; this.template = template; this.generated = generated; this.keyColumns = keyColumns;
        }

        @Override public Object invoke(Object self, Method method, Object[] input) throws Throwable {
            Object[] a = input == null ? new Object[0] : input;
            String name = method.getName();
            if (name.startsWith("set") && a.length >= 2 && a[0] instanceof Integer position && template != null
                    && Set.of("setString", "setInt", "setLong", "setShort", "setByte", "setDouble", "setFloat", "setBigDecimal",
                    "setBoolean", "setBytes", "setDate", "setTimestamp", "setTime", "setObject", "setNull", "setNString").contains(name)) {
                bindings.put(position, bind(name.equals("setNull") ? null : a[1], name.equals("setNull") ? (Integer) a[1] : null));
                return null;
            }
            return switch (name) {
                case "execute", "executeQuery", "executeUpdate", "executeLargeUpdate" -> {
                    String sql = template == null ? (String) a[0] : template;
                    boolean query = execute(sql);
                    yield switch (name) {
                        case "executeQuery" -> result;
                        case "executeUpdate" -> count;
                        case "executeLargeUpdate" -> (long) count;
                        default -> query;
                    };
                }
                case "getResultSet" -> result;
                case "getGeneratedKeys" -> keys;
                case "getUpdateCount" -> count;
                case "getLargeUpdateCount" -> (long) count;
                case "getMoreResults" -> { count = -1; yield false; }
                case "getConnection" -> connection;
                case "clearParameters" -> { bindings.clear(); yield null; }
                case "close" -> { closed = true; yield null; }
                case "isClosed" -> closed;
                case "setQueryTimeout", "setFetchSize", "setMaxRows", "setEscapeProcessing", "setFetchDirection", "clearWarnings", "cancel" -> null;
                case "getResultSetType" -> ResultSet.TYPE_FORWARD_ONLY;
                case "getResultSetConcurrency" -> ResultSet.CONCUR_READ_ONLY;
                default -> basic(self, method, a);
            };
        }

        private boolean execute(String input) throws SQLException {
            String sql = input.trim().replace('`', '"').replaceFirst(";\\s*$", "");
            if (sql.matches("(?is).*\\bFOR\\s+(UPDATE|SHARE)\\b.*"))
                throw new SQLFeatureNotSupportedException("行锁必须在一次业务 RPC 的数据库事务内获取");
            if (!sql.matches("(?is)^(SELECT|WITH|INSERT|UPDATE|DELETE)\\b.*") || sql.contains(";"))
                throw new SQLFeatureNotSupportedException("HTTP 适配器只接受单条数据语句；DDL 使用管理面迁移");
            boolean write = sql.matches("(?is)^(INSERT|UPDATE|DELETE)\\b.*");
            if (write && !sql.matches("(?is).*\\bRETURNING\\b.*"))
                sql += generated ? " RETURNING " + keyColumns.stream().map(c -> "\"" + c.replace("\"", "\"\"") + "\"").collect(java.util.stream.Collectors.joining(","))
                        : " RETURNING 1 AS __campus_changed";
            String compiled = placeholders(sql, bindings);
            List<Object> values = bindings.values().stream().map(Binding::value).toList();
            try {
                JsonNode data = client.callFunction("campus_sql", Map.of("p_sql", compiled, "p_values", values));
                List<String> columns = new ArrayList<>();
                data.path("columns").forEach(c -> columns.add(c.asText()));
                List<List<Object>> dataRows = new ArrayList<>();
                for (JsonNode row : data.path("rows")) {
                    List<Object> cells = new ArrayList<>();
                    for (JsonNode cell : row) cells.add(json.convertValue(cell, Object.class));
                    dataRows.add(cells);
                }
                result = rows(columns, dataRows);
                count = write ? dataRows.size() : -1;
                if (generated) keys = rows(columns, dataRows);
                return !write;
            } catch (CloudbasePostgresHttpClient.DatabaseAccessException e) {
                String state = e.code().startsWith("DATABASE_") ? e.code().substring("DATABASE_".length()) : "08006";
                throw new SQLException("CloudBase 数据请求未完成", state.matches("[0-9A-Z]{5}") ? state : "08006");
            }
        }
    }

    record Binding(Object value, String expression) {}

    static Binding bind(Object value, Integer sqlType) {
        if (value == null) return new Binding(null, "NULL");
        String cast = "text";
        if (value instanceof byte[] bytes) return new Binding(Base64.getEncoder().encodeToString(bytes), "decode($1->>%d,'base64')");
        if (value instanceof Boolean || Objects.equals(sqlType, Types.BOOLEAN)) cast = "boolean";
        else if (value instanceof Integer || value instanceof Short || Objects.equals(sqlType, Types.INTEGER)) cast = "integer";
        else if (value instanceof Long || Objects.equals(sqlType, Types.BIGINT)) cast = "bigint";
        else if (value instanceof Number || Objects.equals(sqlType, Types.DECIMAL) || Objects.equals(sqlType, Types.NUMERIC)) cast = "numeric";
        else if (value instanceof java.sql.Timestamp || value instanceof LocalDateTime || Objects.equals(sqlType, Types.TIMESTAMP)) cast = "timestamp";
        else if (value instanceof java.sql.Date || value instanceof LocalDate || Objects.equals(sqlType, Types.DATE)) cast = "date";
        if (value instanceof java.sql.Timestamp timestamp) value = timestamp.toLocalDateTime().toString();
        else if (value instanceof java.sql.Date date) value = date.toLocalDate().toString();
        else if (value instanceof java.time.temporal.TemporalAccessor) value = value.toString();
        return new Binding(value, "($1->>%d)::" + cast);
    }

    /** 参数保留在 JSON 中，只替换 SQL 模板的绑定占位符，忽略引号内的问号。 */
    static String placeholders(String sql, Map<Integer, Binding> bindings) throws SQLException {
        StringBuilder out = new StringBuilder();
        boolean single = false, quoted = false;
        int parameter = 0;
        for (int i = 0; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'' && !quoted) {
                out.append(c);
                if (single && i + 1 < sql.length() && sql.charAt(i + 1) == '\'') out.append(sql.charAt(++i));
                else single = !single;
            } else if (c == '"' && !single) { quoted = !quoted; out.append(c); }
            else if (c == '?' && !single && !quoted) {
                Binding binding = bindings.get(++parameter);
                if (binding == null) throw new SQLException("SQL 绑定参数缺失", "07001");
                out.append(binding.expression().formatted(parameter - 1));
            } else out.append(c);
        }
        if (parameter != bindings.size()) throw new SQLException("SQL 参数数量不匹配", "07001");
        return out.toString();
    }

    static ResultSet rows(List<String> columns, List<List<Object>> data) {
        return proxy(ResultSet.class, new InvocationHandler() {
            int at = -1; boolean wasNull, closed;
            @Override public Object invoke(Object self, Method m, Object[] input) throws Throwable {
                Object[] a = input == null ? new Object[0] : input;
                String name = m.getName();
                if (name.equals("next")) return ++at < data.size();
                if (name.equals("getMetaData")) return metadata(columns, data);
                if (name.equals("wasNull")) return wasNull;
                if (name.equals("close")) { closed = true; return null; }
                if (name.equals("isClosed")) return closed;
                if (name.equals("findColumn")) return column(columns, a[0]) + 1;
                if (name.equals("getType")) return ResultSet.TYPE_FORWARD_ONLY;
                if (name.equals("getConcurrency")) return ResultSet.CONCUR_READ_ONLY;
                if (name.startsWith("get") && a.length > 0 && (a[0] instanceof String || a[0] instanceof Integer)) {
                    if (at < 0 || at >= data.size()) throw new SQLException("结果游标无效");
                    Object value = data.get(at).get(column(columns, a[0]));
                    wasNull = value == null;
                    Class<?> target = a.length > 1 && a[1] instanceof Class<?> clazz ? clazz : m.getReturnType();
                    if (target == Object.class && value != null) {
                        String label = columns.get(column(columns, a[0]));
                        if (Set.of("image_png", "front_img", "back_img").contains(label)) target = byte[].class;
                        else if (label.endsWith("_at") || Set.of("deadline", "eta_start", "eta_end", "create_time", "update_time").contains(label)) target = Timestamp.class;
                    }
                    return convert(value, target);
                }
                return basic(self, m, a);
            }
        });
    }

    private static ResultSetMetaData metadata(List<String> columns, List<List<Object>> data) {
        return proxy(ResultSetMetaData.class, (self, m, a) -> {
            if (m.getName().equals("getColumnCount")) return columns.size();
            if (a != null && a.length > 0 && a[0] instanceof Integer n) {
                String column = columns.get(n - 1);
                Object sample = data.stream().map(row -> row.get(n - 1)).filter(Objects::nonNull).findFirst().orElse(null);
                int type = sample instanceof Boolean ? Types.BOOLEAN : sample instanceof Number ? Types.NUMERIC : Types.VARCHAR;
                if (Set.of("image_png", "front_img", "back_img").contains(column)) type = Types.BINARY;
                else if (column.endsWith("_at") || Set.of("deadline", "eta_start", "eta_end", "create_time", "update_time").contains(column)) type = Types.TIMESTAMP;
                return switch (m.getName()) {
                    case "getColumnName", "getColumnLabel" -> column;
                    case "getColumnType" -> type;
                    case "getColumnTypeName" -> sample instanceof Number ? "numeric" : "text";
                    case "getColumnClassName" -> sample == null ? String.class.getName() : sample.getClass().getName();
                    case "isNullable" -> ResultSetMetaData.columnNullableUnknown;
                    case "getTableName", "getSchemaName", "getCatalogName" -> "";
                    default -> basic(self, m, a);
                };
            }
            return basic(self, m, a);
        });
    }

    private static int column(List<String> columns, Object key) throws SQLException {
        if (key instanceof Integer n && n >= 1 && n <= columns.size()) return n - 1;
        for (int i = 0; i < columns.size(); i++) if (columns.get(i).equalsIgnoreCase(String.valueOf(key))) return i;
        throw new SQLException("结果列不存在");
    }

    private static Object convert(Object value, Class<?> type) throws SQLException {
        if (value == null) return primitive(type);
        if (type == Object.class || type.isInstance(value)) return value;
        String text = String.valueOf(value);
        try {
            if (type == String.class) return text;
            if (type == byte[].class) return text.startsWith("\\x") ? HexFormat.of().parseHex(text.substring(2)) : Base64.getDecoder().decode(text);
            if (type == LocalDateTime.class) return LocalDateTime.parse(text.replace(' ', 'T'));
            if (type == Timestamp.class) {
                if (text.endsWith("Z") || text.matches(".*[+-]\\d{2}:\\d{2}$")) return Timestamp.from(java.time.OffsetDateTime.parse(text).toInstant());
                return Timestamp.valueOf(text.replace('T', ' '));
            }
            if (type == LocalDate.class) return LocalDate.parse(text);
            if (type == java.sql.Date.class) return java.sql.Date.valueOf(text);
            if (type == boolean.class || type == Boolean.class) return value instanceof Number n ? n.intValue() != 0 : Boolean.parseBoolean(text);
            BigDecimal number = new BigDecimal(text);
            if (type == BigDecimal.class) return number;
            if (type == int.class || type == Integer.class) return number.intValueExact();
            if (type == long.class || type == Long.class) return number.longValueExact();
            if (type == double.class || type == Double.class) return number.doubleValue();
            if (type == float.class || type == Float.class) return number.floatValue();
            if (type == short.class || type == Short.class) return number.shortValueExact();
            if (type == byte.class || type == Byte.class) return number.byteValueExact();
        } catch (RuntimeException e) { throw new SQLException("结果列类型转换失败", "22000"); }
        throw new SQLFeatureNotSupportedException("不支持该结果列类型");
    }

    private static Object basic(Object self, Method method, Object[] args) throws SQLException {
        return switch (method.getName()) {
            case "toString" -> "CloudBase HTTP " + self.getClass().getInterfaces()[0].getSimpleName();
            case "hashCode" -> System.identityHashCode(self);
            case "equals" -> self == args[0];
            case "isWrapperFor" -> ((Class<?>) args[0]).isInstance(self);
            case "unwrap" -> { if (!((Class<?>) args[0]).isInstance(self)) throw new SQLException("无法解包"); yield self; }
            case "getWarnings" -> null;
            default -> {
                if (method.getName().startsWith("execute") || method.getName().startsWith("set")
                        || Set.of("addBatch", "clearBatch").contains(method.getName()))
                    throw new SQLFeatureNotSupportedException("HTTP 数据源不支持该操作");
                yield primitive(method.getReturnType());
            }
        };
    }

    private static Object primitive(Class<?> type) {
        if (!type.isPrimitive() || type == void.class) return null;
        if (type == boolean.class) return false;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return '\0';
        return 0;
    }

    @SuppressWarnings("unchecked") private static <T> T proxy(Class<T> type, InvocationHandler handler) {
        return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
    }
}
