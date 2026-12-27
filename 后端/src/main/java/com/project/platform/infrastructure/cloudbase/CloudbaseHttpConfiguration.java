package com.project.platform.infrastructure.cloudbase;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import javax.sql.DataSource;

@Configuration
@Profile("cloudbase-http")
public class CloudbaseHttpConfiguration {
    @Bean public CloudbasePostgresHttpClient cloudbasePostgresHttpClient(Environment env, ObjectMapper json) {
        return new CloudbasePostgresHttpClient(env.getRequiredProperty("CLOUDBASE_ENV_ID"),
                env.getRequiredProperty("CLOUDBASE_APIKEY"), json);
    }
    @Bean public DataSource cloudbaseHttpDataSource(CloudbasePostgresHttpClient client, ObjectMapper json) {
        return new CloudbaseHttpDataSource(client, json);
    }
}
