package com.hr.agent.application.agent;

import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.agent.AgentDomainModels.AgentAuditLog;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.agent.AgentDomainModels.Decision;
import com.hr.agent.domain.agent.AgentDomainModels.PermissionPolicy;
import com.hr.agent.domain.agent.PermissionDomainService;
import com.hr.agent.infrastructure.persistence.Ids;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;

/** 权限策略与审计治理应用服务。 */
@Service
public class GovernanceApplicationService {

    private final AgentGovernanceRepository repository;
    private final PermissionDomainService permissionService;

    public GovernanceApplicationService(AgentGovernanceRepository repository,
                                        PermissionDomainService permissionService) {
        this.repository = repository;
        this.permissionService = permissionService;
    }

    public List<PermissionPolicy> policies(String roleCode) {
        return repository.findPermissionPolicies(roleCode);
    }

    public PermissionPolicy savePolicy(HrUserContext user, String id, String roleCode, String toolName,
                                       String decision, String ruleContent, String description) {
        if (user.role().name().equals("EMPLOYEE") || user.role().name().equals("DEPT_MANAGER")) {
            throw BizException.forbidden("仅 HR 管理员可维护权限策略");
        }
        String policyId = (id == null || id.isBlank()) ? Ids.next("PM") : id;
        return repository.savePermissionPolicy(new PermissionPolicy(policyId, roleCode, toolName,
                Decision.valueOf(decision == null ? "ASK" : decision.toUpperCase()),
                ruleContent, description, LocalDateTime.now()));
    }

    public boolean deletePolicy(HrUserContext user, String id) {
        if (!user.role().name().equals("HR_ADMIN")) {
            throw BizException.forbidden("仅 HR 管理员可删除权限策略");
        }
        return repository.deletePermissionPolicy(id);
    }

    public List<AgentAuditLog> audits(String sessionId, String toolName, int limit) {
        return repository.findAudits(sessionId, null, toolName, limit);
    }

    public PermissionDomainService.Verdict explain(HrUserContext user, String toolName) {
        return permissionService.decide(user, toolName, java.util.Map.of());
    }
}
