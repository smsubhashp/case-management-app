package com.example.caseapp;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Scans the application plus the Kogito runtime ({@code org.kie.kogito}) and jBPM add-ons ({@code org.jbpm},
 * e.g. JPA user-task storage). Entity/repository packages are listed explicitly because the jBPM add-on
 * declares its own {@code @EntityScan}, which would otherwise hide the application's entities.
 */
@SpringBootApplication(scanBasePackages = {"com.example.caseapp", "org.kie.kogito.**", "org.jbpm.**"})
@EntityScan(basePackages = {"com.example.caseapp", "org.jbpm.usertask.jpa.model"})
@EnableJpaRepositories(basePackages = {"com.example.caseapp"})
@EnableScheduling
@EnableAsync
public class CaseManagementApplication {

    public static void main(String[] args) {
        SpringApplication.run(CaseManagementApplication.class, args);
    }
}
