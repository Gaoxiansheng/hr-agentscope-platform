package com.hr.agent.infrastructure.agentscope.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.agent.AgentDomainModels.AgentGovernanceRepository;
import com.hr.agent.domain.employee.Employee;
import com.hr.agent.domain.employee.EmployeeRepository;
import com.hr.agent.domain.employee.EmploymentType;
import com.hr.agent.domain.employee.HrSupportRecords.HrSupportRepository;
import com.hr.agent.domain.employment.EmploymentDomainService;
import com.hr.agent.domain.skill.SkillDefinitionRepository;
import com.hr.agent.infrastructure.rag.HrKnowledgeBase;
import io.agentscope.core.rag.model.Document;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * AgentScope 注解式人事工具集（@Tool / @ToolParam）。
 * 每个工具通过框架自动注入 HrUserContext（来自 RuntimeContext 类型化属性），
 * 实现服务端身份绑定、行级数据隔离与敏感字段脱敏，模型无法伪造 user 参数。
 */
@Component
public class HrTools {

    private final EmployeeRepository employeeRepository;
    private final EmploymentDomainService employmentService;
    private final HrSupportRepository supportRepository;
    private final AgentGovernanceRepository governanceRepository;
    private final SkillDefinitionRepository skillRepository;
    private final HrKnowledgeBase knowledgeBase;
    private final ObjectMapper mapper;

    public HrTools(EmployeeRepository employeeRepository, EmploymentDomainService employmentService,
                   HrSupportRepository supportRepository, AgentGovernanceRepository governanceRepository,
                   SkillDefinitionRepository skillRepository, HrKnowledgeBase knowledgeBase,
                   ObjectMapper mapper) {
        this.employeeRepository = employeeRepository;
        this.employmentService = employmentService;
        this.supportRepository = supportRepository;
        this.governanceRepository = governanceRepository;
        this.skillRepository = skillRepository;
        this.knowledgeBase = knowledgeBase;
        this.mapper = mapper;
    }

    private String json(Object obj) {
        try {
            return mapper.writeValueAsString(obj);
        } catch (Exception ex) {
            return "{\"error\":\"" + ex.getMessage().replace("\"", "'") + "\"}";
        }
    }

    private boolean salaryAllowed(HrUserContext user) {
        return user != null && user.isSensitiveAllowed();
    }

    private void assertScope(HrUserContext user, Employee employee) {
        if (user == null) return;
        if (user.role().name().equals("DEPT_MANAGER") && !user.departmentId().equals(employee.getDepartmentId())) {
            throw BizException.forbidden("部门经理仅可访问本部门员工档案");
        }
        if (user.role().name().equals("EMPLOYEE") && !user.userId().equals(employee.getId())) {
            throw BizException.forbidden("普通员工仅可查看本人档案");
        }
    }

    // ======================= 花名册查询 =======================

    @Tool(name = "hr_employee_query", description = "按关键词、部门、状态分页查询花名册人员；返回脱敏后的员工列表。", readOnly = true, concurrencySafe = true)
    public String employeeQuery(HrUserContext user,
                                @ToolParam(name = "keyword", description = "姓名/工号/岗位/邮箱关键词", required = false) String keyword,
                                @ToolParam(name = "departmentId", description = "部门编号，如 D002", required = false) String departmentId,
                                @ToolParam(name = "status", description = "员工状态：PROBATION/ACTIVE/ON_LEAVE/TRANSFERRING/OFFBOARDING/LEFT", required = false) String status,
                                @ToolParam(name = "page", description = "页码，从 1 开始", required = false) Integer page,
                                @ToolParam(name = "size", description = "每页条数，默认 20", required = false) Integer size) {
        String dept = departmentId;
        if (user != null && user.role().name().equals("DEPT_MANAGER")) {
            dept = user.departmentId();
        }
        var result = employeeRepository.findPage(page == null ? 1 : page, size == null ? 20 : size,
                keyword, dept, status);
        List<Map<String, Object>> items = result.items().stream()
                .map(e -> e.toMaskedView(salaryAllowed(user))).toList();
        return json(Map.of("total", result.total(), "page", result.page(), "size", result.size(), "items", items));
    }

    @Tool(name = "hr_employee_get", description = "根据员工 ID 或工号获取单名员工完整档案（脱敏）与年假余额。", readOnly = true, concurrencySafe = true)
    public String employeeGet(HrUserContext user,
                              @ToolParam(name = "employeeIdOrNo", description = "员工 ID 如 E1008 或工号 E0008") String employeeIdOrNo) {
        Employee e = employeeRepository.findById(employeeIdOrNo)
                .or(() -> employeeRepository.findByEmployeeNo(employeeIdOrNo))
                .orElseThrow(() -> BizException.notFound("未找到员工: " + employeeIdOrNo));
        assertScope(user, e);
        Map<String, Object> view = e.toMaskedView(salaryAllowed(user));
        view.put("annualLeaveRemaining", e.getLeaveAnnualTotal() - e.getLeaveAnnualUsed());
        return json(view);
    }

    @Tool(name = "hr_roster_stats", description = "统计花名册总人数、在职/试用/离职人数、各部门分布与状态分布。", readOnly = true, concurrencySafe = true)
    public String rosterStats(HrUserContext user) {
        return json(Map.of(
                "total", employeeRepository.count(),
                "byDepartment", employeeRepository.countByDepartment(),
                "byStatus", employeeRepository.countByStatus(),
                "departments", supportRepository.findDepartments()));
    }

    @Tool(name = "hr_department_list", description = "查询组织架构与部门负责人、编制预算。", readOnly = true, concurrencySafe = true)
    public String departmentList(HrUserContext user) {
        return json(supportRepository.findDepartments());
    }

    // ======================= 花名册增删改 =======================

    @Tool(name = "hr_employee_create", description = "新增花名册员工并办理入职：自动分配工号、生成异动记录。")
    public String employeeCreate(HrUserContext user,
                                 @ToolParam(name = "name", description = "员工姓名") String name,
                                 @ToolParam(name = "departmentId", description = "部门编号，如 D002") String departmentId,
                                 @ToolParam(name = "position", description = "岗位名称") String position,
                                 @ToolParam(name = "jobLevel", description = "职级，如 P6") String jobLevel,
                                 @ToolParam(name = "hireDate", description = "入职日期 yyyy-MM-dd", required = false) String hireDate,
                                 @ToolParam(name = "phone", description = "联系电话", required = false) String phone,
                                 @ToolParam(name = "email", description = "企业邮箱", required = false) String email,
                                 @ToolParam(name = "salaryMonthly", description = "月薪（仅授权角色可见）", required = false) Double salaryMonthly,
                                 @ToolParam(name = "location", description = "办公地", required = false) String location) {
        Employee created = employmentService.onboarding(name, departmentId, departmentName(departmentId),
                position, jobLevel, EmploymentType.FULL_TIME, hireDate, phone, email,
                salaryMonthly == null ? BigDecimal.ZERO : BigDecimal.valueOf(salaryMonthly),
                location, null, user);
        return json(Map.of("message", "入职登记成功", "employee", created.toMaskedView(salaryAllowed(user))));
    }

    @Tool(name = "hr_employee_update", description = "更新员工基础档案（姓名、联系方式、岗位、职级、办公地、薪资），写入异动流水。")
    public String employeeUpdate(HrUserContext user,
                                 @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                                 @ToolParam(name = "name", description = "姓名", required = false) String name,
                                 @ToolParam(name = "phone", description = "联系电话", required = false) String phone,
                                 @ToolParam(name = "email", description = "邮箱", required = false) String email,
                                 @ToolParam(name = "position", description = "岗位", required = false) String position,
                                 @ToolParam(name = "jobLevel", description = "职级", required = false) String jobLevel,
                                 @ToolParam(name = "location", description = "办公地", required = false) String location,
                                 @ToolParam(name = "salaryMonthly", description = "月薪", required = false) Double salaryMonthly,
                                 @ToolParam(name = "remark", description = "备注", required = false) String remark) {
        Employee e = resolve(employeeId);
        Employee saved = employmentService.updateProfile(e.getId(), name, phone, email, position, jobLevel,
                location, salaryMonthly == null ? null : BigDecimal.valueOf(salaryMonthly), remark, user);
        return json(Map.of("message", "档案更新成功", "employee", saved.toMaskedView(salaryAllowed(user))));
    }

    @Tool(name = "hr_employee_delete", description = "物理删除已离职员工档案（在职员工禁止删除，需先办理离职）。")
    public String employeeDelete(HrUserContext user,
                                 @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                                 @ToolParam(name = "reason", description = "删除原因", required = false) String reason) {
        Employee e = resolve(employeeId);
        employmentService.delete(e.getId(), reason, user);
        return json(Map.of("message", "已删除离职员工档案", "employeeId", e.getId()));
    }

    // ======================= 入转调离 =======================

    @Tool(name = "hr_onboarding", description = "办理员工入职：创建花名册、分配工号、记录入职异动与试用期状态。")
    public String onboarding(HrUserContext user,
                             @ToolParam(name = "name", description = "姓名") String name,
                             @ToolParam(name = "departmentId", description = "部门编号") String departmentId,
                             @ToolParam(name = "position", description = "岗位") String position,
                             @ToolParam(name = "jobLevel", description = "职级", required = false) String jobLevel,
                             @ToolParam(name = "hireDate", description = "入职日期 yyyy-MM-dd", required = false) String hireDate,
                             @ToolParam(name = "phone", description = "手机号", required = false) String phone,
                             @ToolParam(name = "email", description = "邮箱", required = false) String email,
                             @ToolParam(name = "salaryMonthly", description = "月薪", required = false) Double salaryMonthly,
                             @ToolParam(name = "location", description = "工作地", required = false) String location,
                             @ToolParam(name = "employmentType", description = "FULL_TIME/INTERN/CONTRACTOR", required = false) String employmentType) {
        Employee e = employmentService.onboarding(name, departmentId, departmentName(departmentId), position,
                jobLevel, EmploymentType.from(employmentType), hireDate, phone, email,
                salaryMonthly == null ? BigDecimal.ZERO : BigDecimal.valueOf(salaryMonthly),
                location, null, user);
        return json(Map.of("message", "入职办理成功", "employee", e.toMaskedView(salaryAllowed(user))));
    }

    @Tool(name = "hr_regularization", description = "办理试用期员工转正，更新状态与年假额度并记录异动。", readOnly = false)
    public String regularization(HrUserContext user,
                                 @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                                 @ToolParam(name = "regularDate", description = "转正日期 yyyy-MM-dd", required = false) String regularDate,
                                 @ToolParam(name = "reason", description = "转正说明", required = false) String reason) {
        Employee e = resolve(employeeId);
        Employee saved = employmentService.regularize(e.getId(), regularDate, reason, user);
        return json(Map.of("message", "转正办理成功", "employee", saved.toMaskedView(salaryAllowed(user))));
    }

    @Tool(name = "hr_transfer", description = "办理员工调岗：变更部门/岗位/职级/汇报线/薪资，写入调岗前后快照。")
    public String transfer(HrUserContext user,
                           @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                           @ToolParam(name = "departmentId", description = "目标部门编号", required = false) String departmentId,
                           @ToolParam(name = "position", description = "目标岗位", required = false) String position,
                           @ToolParam(name = "jobLevel", description = "目标职级", required = false) String jobLevel,
                           @ToolParam(name = "managerId", description = "新直属主管 ID", required = false) String managerId,
                           @ToolParam(name = "newSalary", description = "调整后月薪", required = false) Double newSalary,
                           @ToolParam(name = "effectiveDate", description = "生效日期", required = false) String effectiveDate,
                           @ToolParam(name = "reason", description = "调岗原因", required = false) String reason) {
        Employee e = resolve(employeeId);
        Employee saved = employmentService.transfer(e.getId(), departmentId, departmentName(departmentId),
                position, jobLevel, managerId, newSalary == null ? null : BigDecimal.valueOf(newSalary),
                effectiveDate, reason, user);
        return json(Map.of("message", "调岗办理成功", "employee", saved.toMaskedView(salaryAllowed(user))));
    }

    @Tool(name = "hr_offboarding", description = "办理员工离职：冻结档案、记录离职原因与异动流水，需权限审批。")
    public String offboarding(HrUserContext user,
                              @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                              @ToolParam(name = "effectiveDate", description = "最后工作日", required = false) String effectiveDate,
                              @ToolParam(name = "reason", description = "离职原因") String reason) {
        Employee e = resolve(employeeId);
        Employee saved = employmentService.offboard(e.getId(), effectiveDate, reason, user);
        return json(Map.of("message", "离职办理成功，请同步回收系统权限", "employee", saved.toMaskedView(salaryAllowed(user))));
    }

    @Tool(name = "hr_employment_history", description = "查询员工入转调离全量异动流水与前后快照。", readOnly = true, concurrencySafe = true)
    public String employmentHistory(HrUserContext user,
                                    @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId) {
        Employee e = resolve(employeeId);
        return json(employmentService.history(e.getId()));
    }

    // ======================= RAG / 审计 / 拓展场景 =======================

    @Tool(name = "hr_policy_retrieve", description = "从人事制度知识库（RAG / Qdrant）检索入职、转正、调岗、离职、考勤、薪酬保密等制度条款。", readOnly = true, concurrencySafe = true)
    public String policyRetrieve(HrUserContext user,
                                 @ToolParam(name = "query", description = "检索问题，如：试用期多久、离职交接清单、年假天数") String query,
                                 @ToolParam(name = "limit", description = "返回片段数量，默认 3", required = false) Integer limit) {
        List<Document> docs = knowledgeBase.retrieve(query, limit == null ? 3 : limit, 0.0);
        List<Map<String, Object>> hits = new ArrayList<>();
        for (Document d : docs) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("title", d.getPayloadValue("title"));
            item.put("category", d.getPayloadValue("category"));
            item.put("version", d.getPayloadValue("version"));
            item.put("score", d.getScore());
            item.put("content", d.getMetadata().getContentText());
            hits.add(item);
        }
        return json(Map.of("query", query, "backend", knowledgeBase.backend(), "count", hits.size(), "results", hits));
    }

    @Tool(name = "hr_audit_query", description = "查询 Agent 工具调用审计日志与权限决策记录。", readOnly = true, concurrencySafe = true)
    public String auditQuery(HrUserContext user,
                             @ToolParam(name = "sessionId", description = "会话 ID", required = false) String sessionId,
                             @ToolParam(name = "toolName", description = "工具名", required = false) String toolName,
                             @ToolParam(name = "limit", description = "返回条数，默认 20", required = false) Integer limit) {
        return json(governanceRepository.findAudits(sessionId, null, toolName, limit == null ? 20 : limit));
    }

    @Tool(name = "hr_skill_catalog", description = "列出当前可用的 Skill 编排流程及其步骤定义。", readOnly = true, concurrencySafe = true)
    public String skillCatalog(HrUserContext user) {
        return json(skillRepository.findAll(true));
    }

    @Tool(name = "hr_candidate_list", description = "查询招聘候选人及面试阶段。", readOnly = true, concurrencySafe = true)
    public String candidateList(HrUserContext user,
                                @ToolParam(name = "stage", description = "阶段：SCREENING/INTERVIEW/OFFER/HIRED", required = false) String stage) {
        return json(supportRepository.findCandidates(stage));
    }

    @Tool(name = "hr_leave_list", description = "查询请假申请记录。", readOnly = true, concurrencySafe = true)
    public String leaveList(HrUserContext user,
                            @ToolParam(name = "employeeId", description = "员工 ID", required = false) String employeeId,
                            @ToolParam(name = "status", description = "PENDING/APPROVED/REJECTED", required = false) String status) {
        return json(supportRepository.findLeaveRequests(employeeId, status));
    }

    @Tool(name = "hr_leave_apply", description = "为员工提交请假申请。")
    public String leaveApply(HrUserContext user,
                             @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                             @ToolParam(name = "leaveType", description = "ANNUAL/SICK/PARENTAL/PERSONAL") String leaveType,
                             @ToolParam(name = "startDate", description = "开始日期 yyyy-MM-dd") String startDate,
                             @ToolParam(name = "endDate", description = "结束日期 yyyy-MM-dd") String endDate,
                             @ToolParam(name = "days", description = "请假天数") Double days,
                             @ToolParam(name = "reason", description = "请假事由", required = false) String reason) {
        Employee e = resolve(employeeId);
        var saved = supportRepository.saveLeaveRequest(new com.hr.agent.domain.employee.HrSupportRecords.LeaveRequest(
                null, e.getId(), e.getName(), leaveType, startDate, endDate,
                BigDecimal.valueOf(days == null ? 1 : days), reason, "PENDING", null));
        return json(Map.of("message", "请假申请已提交", "request", saved));
    }

    @Tool(name = "hr_performance_list", description = "查询员工绩效考核记录。", readOnly = true, concurrencySafe = true)
    public String performanceList(HrUserContext user,
                                  @ToolParam(name = "employeeId", description = "员工 ID", required = false) String employeeId) {
        return json(supportRepository.findPerformanceReviews(employeeId));
    }

    @Tool(name = "hr_training_list", description = "查询员工培训计划。", readOnly = true, concurrencySafe = true)
    public String trainingList(HrUserContext user,
                               @ToolParam(name = "employeeId", description = "员工 ID", required = false) String employeeId) {
        return json(supportRepository.findTrainingPlans(employeeId));
    }

    @Tool(name = "hr_training_create", description = "为员工安排培训课程。")
    public String trainingCreate(HrUserContext user,
                                 @ToolParam(name = "employeeId", description = "员工 ID 或工号") String employeeId,
                                 @ToolParam(name = "courseName", description = "课程名称") String courseName,
                                 @ToolParam(name = "plannedDate", description = "计划日期", required = false) String plannedDate) {
        Employee e = resolve(employeeId);
        var plan = supportRepository.saveTrainingPlan(new com.hr.agent.domain.employee.HrSupportRecords.TrainingPlan(
                null, e.getId(), e.getName(), courseName, plannedDate, "PLANNED"));
        return json(Map.of("message", "培训计划已创建", "plan", plan));
    }

    @Tool(name = "hr_salary_summary", description = "汇总各部门薪酬成本（受 hr:salary:read 权限严格控制）。", readOnly = true)
    public String salarySummary(HrUserContext user) {
        if (!salaryAllowed(user)) {
            throw BizException.forbidden("当前角色无权查看薪酬汇总");
        }
        return json(supportRepository.payrollSummary());
    }

    private Employee resolve(String idOrNo) {
        return employeeRepository.findById(idOrNo)
                .or(() -> employeeRepository.findByEmployeeNo(idOrNo))
                .orElseThrow(() -> BizException.notFound("员工不存在: " + idOrNo));
    }

    private String departmentName(String departmentId) {
        if (departmentId == null || departmentId.isBlank()) return "未分配部门";
        return supportRepository.findDepartments().stream()
                .filter(d -> d.id().equals(departmentId))
                .map(com.hr.agent.domain.employee.HrSupportRecords.Department::name)
                .findFirst().orElse("未知部门");
    }
}
