package com.project.platform.mapper;

import com.project.platform.entity.PhoneChallenge;
import org.apache.ibatis.annotations.Delete;
import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;

public interface PhoneAuthMapper {
    @Insert("INSERT IGNORE INTO campus_phone_guard (phone) VALUES (#{phone})")
    @Insert(value = "INSERT INTO campus_phone_guard (phone) VALUES (#{phone}) ON CONFLICT (phone) DO NOTHING", databaseId = "postgresql")
    void guard(String phone);

    @Select("SELECT active_challenge FROM campus_phone_guard WHERE phone = #{phone} FOR UPDATE")
    String lock(String phone);

    @Select("SELECT last_sent_at FROM campus_phone_guard WHERE phone = #{phone}")
    LocalDateTime lastSent(String phone);

    @Update("UPDATE campus_phone_guard SET active_challenge = #{id}, last_sent_at = #{now} WHERE phone = #{phone}")
    void reserve(@Param("phone") String phone, @Param("id") String id, @Param("now") LocalDateTime now);

    @Insert("INSERT INTO campus_phone_challenge (id, phone, purpose, actor_id, status, attempts, code_hash, expires_at) "
            + "VALUES (#{id}, #{phone}, #{purpose}, #{actorId}, #{status}, 0, #{codeHash}, #{expiresAt})")
    void insertChallenge(PhoneChallenge challenge);

    @Select("SELECT * FROM campus_phone_challenge WHERE id = #{id}")
    PhoneChallenge challenge(String id);

    @Update("UPDATE campus_phone_challenge SET status = #{status}, attempts = #{attempts}, code_hash = #{codeHash} WHERE id = #{id}")
    void updateChallenge(PhoneChallenge challenge);

    @Insert("INSERT INTO campus_auth_rate (bucket_key, hits, expires_at) VALUES (#{key}, 1, #{expires}) "
            + "ON DUPLICATE KEY UPDATE hits = hits + 1")
    @Insert(value = "INSERT INTO campus_auth_rate (bucket_key, hits, expires_at) VALUES (#{key}, 1, #{expires}) "
            + "ON CONFLICT (bucket_key) DO UPDATE SET hits = campus_auth_rate.hits + 1", databaseId = "postgresql")
    void hit(@Param("key") String key, @Param("expires") LocalDateTime expires);

    @Select("SELECT hits FROM campus_auth_rate WHERE bucket_key = #{key}")
    long hits(String key);

    @Delete("DELETE FROM campus_auth_rate WHERE expires_at < #{now}")
    void cleanupRates(LocalDateTime now);

    @Delete("DELETE FROM campus_phone_challenge WHERE expires_at < #{before}")
    void cleanupChallenges(LocalDateTime before);

    @Select("SELECT user_id FROM campus_phone_identity WHERE phone = #{phone}")
    Integer userByPhone(String phone);

    @Select("SELECT phone FROM campus_phone_identity WHERE user_id = #{id}")
    String phoneByUser(Integer id);

    @Insert("INSERT INTO campus_phone_identity (phone, user_id) VALUES (#{phone}, #{id})")
    void bind(@Param("phone") String phone, @Param("id") Integer id);
}
