package com.hr.agent.app;

import com.hr.agent.infrastructure.agentscope.config.AgentScopeProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

/** HR AgentScope Platform 启动入口。 */
@SpringBootApplication(scanBasePackages = "com.hr.agent")
@EnableConfigurationProperties(AgentScopeProperties.class)
public class HrAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(HrAgentApplication.class, args);
    }
}
