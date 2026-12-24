package com.hr.agent.infrastructure.config;

import com.hr.agent.domain.agent.AgentDomainModels;
import com.hr.agent.domain.agent.PermissionDomainService;
import com.hr.agent.domain.employment.EmploymentDomainService;
import com.hr.agent.domain.employment.EmploymentEventRepository;
import com.hr.agent.domain.employee.EmployeeRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 领域服务装配：保持 hr-domain 层零 Spring 依赖，由基础设施层完成依赖注入。
 */
@Configuration
public class DomainServiceConfiguration {

    @Bean
    public EmploymentDomainService employmentDomainService(EmployeeRepository employeeRepository,
                                                            EmploymentEventRepository eventRepository) {
        return new EmploymentDomainService(employeeRepository, eventRepository);
    }

    @Bean
    public PermissionDomainService permissionDomainService(AgentDomainModels.AgentGovernanceRepository repository) {
        return new PermissionDomainService(repository);
    }
}
