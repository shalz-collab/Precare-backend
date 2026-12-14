package com.precare;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
// Repositories are declared as nested interfaces next to the entities of each feature.
@EnableJpaRepositories(considerNestedRepositories = true)
public class PreCareApplication {

    public static void main(String[] args) {
        SpringApplication.run(PreCareApplication.class, args);
    }
}
