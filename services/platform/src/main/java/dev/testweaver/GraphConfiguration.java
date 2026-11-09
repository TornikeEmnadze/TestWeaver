package dev.testweaver;

import java.util.concurrent.TimeUnit;
import org.neo4j.driver.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.boot.actuate.health.*;

@Configuration
class GraphConfiguration {
    @Bean(destroyMethod = "close")
    Driver graphDriver(@Value("${testweaver.neo4j.uri}") String uri,
                       @Value("${testweaver.neo4j.username}") String user,
                       @Value("${testweaver.neo4j.password}") String password) {
        return GraphDatabase.driver(uri, AuthTokens.basic(user, password), Config.builder()
                .withConnectionTimeout(3, TimeUnit.SECONDS)
                .withConnectionAcquisitionTimeout(3, TimeUnit.SECONDS)
                .withMaxTransactionRetryTime(3, TimeUnit.SECONDS).withMaxConnectionPoolSize(5).build());
    }

    @Bean
    HealthIndicator neo4jHealthIndicator(Driver driver) {
        return () -> {
            try { driver.verifyConnectivity(); return Health.up().build(); }
            catch (Exception e) { return Health.down().build(); }
        };
    }
}
