package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import java.sql.*;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

class CloudbaseHttpDataSourceTest {
    private final ObjectMapper json = new ObjectMapper();
    private CloudbaseHttpDataSource source(CloudbasePostgresHttpClientTest.RecordingClient transport) {
        return new CloudbaseHttpDataSource(new CloudbasePostgresHttpClient("demo-env", "test-only-server-key", json, transport), json);
    }

    @Test void refusingJdbcTransactionsAndUnscopedRowLocksSendsNoWrite() throws Exception {
        var transport = new CloudbasePostgresHttpClientTest.RecordingClient(200, "{}");
        try (var connection = source(transport).getConnection()) {
            assertThrows(SQLFeatureNotSupportedException.class, () -> connection.setAutoCommit(false));
            assertThrows(SQLFeatureNotSupportedException.class, () -> connection.prepareStatement("SELECT id FROM example FOR UPDATE").executeQuery());
            assertThrows(SQLFeatureNotSupportedException.class, () -> connection.createStatement().executeBatch());
            assertTrue(connection.getAutoCommit());
        }
        assertEquals(0, transport.requests.size());
    }

    @Test void boundValuesAndGeneratedIdUseOneRpcWithoutSqlInterpolation() throws Exception {
        var transport = new CloudbasePostgresHttpClientTest.RecordingClient(200, "{\"columns\":[\"id\"],\"rows\":[[19]]}");
        try (var connection = source(transport).getConnection();
             var statement = connection.prepareStatement("INSERT INTO example(name,score) VALUES (?,?)", Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, "x'; DROP TABLE example; --");
            statement.setNull(2, Types.INTEGER);
            assertEquals(1, statement.executeUpdate());
            var keys = statement.getGeneratedKeys(); assertTrue(keys.next()); assertEquals(19, keys.getInt(1));
        }
        var body = json.readTree(CloudbasePostgresHttpClientTest.body(transport.onlyRequest()));
        assertTrue(body.path("p_sql").asText().contains("($1->>0)::text,NULL"));
        assertFalse(body.path("p_sql").asText().contains("DROP TABLE"));
        assertEquals("x'; DROP TABLE example; --", body.path("p_values").get(0).asText());
        assertTrue(body.path("p_values").get(1).isNull());
    }

    @Test void jdbcTemplatePreservesColumnOrderPrivateBinaryAndTimestampTypes() throws Exception {
        var transport = new CloudbasePostgresHttpClientTest.RecordingClient(200,
                "{\"columns\":[\"user_id\",\"front_img\",\"created_at\"],\"rows\":[[7,\"\\\\x0102\",\"2026-12-25T10:00:00\"]]}");
        var rows = new JdbcTemplate(source(transport)).queryForList("SELECT user_id,front_img,created_at FROM example");
        assertEquals(7, ((Number) rows.get(0).get("user_id")).intValue());
        assertArrayEquals(new byte[]{1,2}, (byte[]) rows.get(0).get("front_img"));
        assertEquals(Timestamp.valueOf("2026-12-25 10:00:00"), rows.get(0).get("created_at"));
    }

    @Test void quotedQuestionMarksAreNotParameters() throws Exception {
        String sql = CloudbaseHttpDataSource.placeholders("SELECT '?' AS label, ? AS id, \"a?b\" FROM example",
                Map.of(1, CloudbaseHttpDataSource.bind(7, Types.INTEGER)));
        assertEquals("SELECT '?' AS label, ($1->>0)::integer AS id, \"a?b\" FROM example", sql);
    }
}
