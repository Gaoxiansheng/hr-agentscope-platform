package com.hr.agent.application.employee;

import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.common.PageResult;
import com.hr.agent.domain.employee.Employee;
import com.hr.agent.domain.employee.EmployeeRepository;
import com.hr.agent.domain.employee.EmploymentType;
import com.hr.agent.domain.employee.HrSupportRecords;
import com.hr.agent.domain.employment.EmploymentDomainService;
import com.hr.agent.domain.employment.EmploymentEvent;
import com.hr.agent.infrastructure.cache.RedisCacheService;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 人事应用服务：花名册增删改查、入转调离、拓展人事场景与统计报表。
 * 权限二次校验（应用层）+ 领域服务不变式 + Redis 热点缓存。
 */
@Service
public class EmployeeApplicationService {

    private final EmployeeRepository employeeRepository;
    private final EmploymentDomainService employmentService;
    private final com.hr.agent.domain.employment.EmploymentEventRepository eventRepository;
    private final HrSupportRecords.HrSupportRepository supportRepository;
    private final RedisCacheService cache;

    public EmployeeApplicationService(EmployeeRepository employeeRepository,
                                      EmploymentDomainService employmentService,
                                      com.hr.agent.domain.employment.EmploymentEventRepository eventRepository,
                                      HrSupportRecords.HrSupportRepository supportRepository,
                                      RedisCacheService cache) {
        this.employeeRepository = employeeRepository;
        this.employmentService = employmentService;
        this.eventRepository = eventRepository;
        this.supportRepository = supportRepository;
        this.cache = cache;
    }

    public PageResult<Map<String, Object>> query(HrUserContext user, int page, int size,
                                                 String keyword, String departmentId, String status) {
        String dept = departmentId;
        if (user.role() == com.hr.agent.common.HrRole.DEPT_MANAGER) {
            dept = user.departmentId();
        }
        var result = employeeRepository.findPage(page, size, keyword, dept, status);
        return PageResult.of(result.items().stream().map(e -> view(user, e)).toList(),
                result.total(), result.page(), result.size());
    }

    public Map<String, Object> get(HrUserContext user, String idOrNo) {
        Employee e = resolve(idOrNo);
        assertScope(user, e);
        Map<String, Object> view = view(user, e);
        view.put("annualLeaveRemaining", e.getLeaveAnnualTotal() - e.getLeaveAnnualUsed());
        view.put("events", employmentService.history(e.getId()));
        return view;
    }

    public Map<String, Object> create(HrUserContext user, Map<String, Object> body) {
        requirePermission(user, "hr:lifecycle");
        Employee e = employmentService.onboarding(
                str(body, "name"), str(body, "departmentId"), departmentName(str(body, "departmentId")),
                str(body, "position"), str(body, "jobLevel"),
                EmploymentType.from(str(body, "employmentType")), str(body, "hireDate"),
                str(body, "phone"), str(body, "email"), decimal(body, "salaryMonthly"),
                str(body, "location"), str(body, "managerId"), user);
        return view(user, e);
    }

    public Map<String, Object> update(HrUserContext user, String id, Map<String, Object> body) {
        requirePermission(user, "hr:write");
        Employee e = resolve(id);
        assertScope(user, e);
        Employee saved = employmentService.updateProfile(
                e.getId(), str(body, "name"), str(body, "phone"), str(body, "email"),
                str(body, "position"), str(body, "jobLevel"), str(body, "location"),
                decimalOrNull(body, "salaryMonthly"), str(body, "remark"), user);
        return view(user, saved);
    }

    public void delete(HrUserContext user, String id, String reason) {
        requirePermission(user, "hr:lifecycle");
        employmentService.delete(resolve(id).getId(), reason, user);
        cache.delete("roster:stats");
    }

    public Map<String, Object> regularize(HrUserContext user, String id, String regularDate, String reason) {
        requirePermission(user, "hr:lifecycle");
        return view(user, employmentService.regularize(resolve(id).getId(), regularDate, reason, user));
    }

    public Map<String, Object> transfer(HrUserContext user, String id, Map<String, Object> body) {
        requirePermission(user, "hr:lifecycle");
        return view(user, employmentService.transfer(resolve(id).getId(),
                str(body, "departmentId"), departmentName(str(body, "departmentId")),
                str(body, "position"), str(body, "jobLevel"), str(body, "managerId"),
                decimalOrNull(body, "newSalary"), str(body, "effectiveDate"),
                str(body, "reason"), user));
    }

    public Map<String, Object> offboard(HrUserContext user, String id, String effectiveDate, String reason) {
        requirePermission(user, "hr:lifecycle");
        return view(user, employmentService.offboard(resolve(id).getId(), effectiveDate, reason, user));
    }

    public List<EmploymentEvent> history(String idOrNo) {
        return employmentService.history(resolve(idOrNo).getId());
    }

    public List<EmploymentEvent> recentEvents(int limit) {
        return eventRepository.findRecent(limit);
    }

    public Map<String, Object> stats() {
        String cached = cache.get("roster:stats");
        if (cached != null) {
            try {
                return new com.fasterxml.jackson.databind.ObjectMapper().readValue(cached, Map.class);
            } catch (Exception ignored) {}
        }
        Map<String, Object> stats = new LinkedHashMap<>();
        stats.put("total", employeeRepository.count());
        stats.put("byDepartment", employeeRepository.countByDepartment());
        stats.put("byStatus", employeeRepository.countByStatus());
        stats.put("departments", supportRepository.findDepartments());
        try {
            cache.put("roster:stats", new com.fasterxml.jackson.databind.ObjectMapper().writeValueAsString(stats),
                    Duration.ofMinutes(2));
        } catch (Exception ignored) {}
        return stats;
    }

    public Map<String, Object> extended(HrUserContext user, String kind, String employeeId, String status) {
        return switch (kind) {
            case "departments" -> Map.of("items", supportRepository.findDepartments());
            case "candidates" -> Map.of("items", supportRepository.findCandidates(status));
            case "leaves" -> Map.of("items", supportRepository.findLeaveRequests(employeeId, status));
            case "performance" -> Map.of("items", supportRepository.findPerformanceReviews(employeeId));
            case "training" -> Map.of("items", supportRepository.findTrainingPlans(employeeId));
            case "payroll" -> {
                requirePermission(user, "hr:salary:read");
                yield supportRepository.payrollSummary();
            }
            default -> throw BizException.badRequest("未知拓展场景: " + kind);
        };
    }

    public Map<String, Object> createExtended(HrUserContext user, String kind, Map<String, Object> body) {
        return switch (kind) {
            case "candidate" -> Map.of("item", supportRepository.saveCandidate(
                    new HrSupportRecords.Candidate(null, str(body, "name"), str(body, "phone"),
                            str(body, "email"), str(body, "position"), str(body, "departmentId"),
                            str(body, "stage"), str(body, "source"), str(body, "interviewer"),
                            decimal(body, "expectedSalary"), str(body, "remark"))));
            case "leave" -> {
                Employee e = resolve(str(body, "employeeId"));
                yield Map.of("item", supportRepository.saveLeaveRequest(new HrSupportRecords.LeaveRequest(
                        null, e.getId(), e.getName(), str(body, "leaveType"), str(body, "startDate"),
                        str(body, "endDate"), decimal(body, "days"), str(body, "reason"), "PENDING", null)));
            }
            case "leave-approve" -> {
                requirePermission(user, "hr:lifecycle");
                yield Map.of("approved", supportRepository.approveLeaveRequest(str(body, "id"), user.displayName()));
            }
            case "performance" -> {
                Employee e = resolve(str(body, "employeeId"));
                yield Map.of("item", supportRepository.savePerformanceReview(new HrSupportRecords.PerformanceReview(
                        null, e.getId(), e.getName(), str(body, "period"), decimal(body, "score"),
                        str(body, "grade"), user.displayName(), str(body, "comment"))));
            }
            case "training" -> {
                Employee e = resolve(str(body, "employeeId"));
                yield Map.of("item", supportRepository.saveTrainingPlan(new HrSupportRecords.TrainingPlan(
                        null, e.getId(), e.getName(), str(body, "courseName"), str(body, "plannedDate"), "PLANNED")));
            }
            default -> throw BizException.badRequest("未知创建类型: " + kind);
        };
    }

    private void requirePermission(HrUserContext user, String permission) {
        if (!user.can(permission)) {
            throw BizException.forbidden("当前角色 " + user.role().label() + " 缺少权限: " + permission);
        }
    }

    private void assertScope(HrUserContext user, Employee e) {
        if (user.role() == com.hr.agent.common.HrRole.DEPT_MANAGER
                && !user.departmentId().equals(e.getDepartmentId())) {
            throw BizException.forbidden("仅可访问本部门员工档案");
        }
        if (user.role() == com.hr.agent.common.HrRole.EMPLOYEE
                && !user.userId().equals(e.getId())) {
            throw BizException.forbidden("仅可查看本人档案");
        }
    }

    private Map<String, Object> view(HrUserContext user, Employee e) {
        return e.toMaskedView(user.isSensitiveAllowed());
    }

    private Employee resolve(String idOrNo) {
        return employeeRepository.findById(idOrNo)
                .or(() -> employeeRepository.findByEmployeeNo(idOrNo))
                .orElseThrow(() -> BizException.notFound("员工不存在: " + idOrNo));
    }

    private String departmentName(String id) {
        if (id == null || id.isBlank()) return "未分配部门";
        return supportRepository.findDepartments().stream()
                .filter(d -> d.id().equals(id))
                .map(HrSupportRecords.Department::name)
                .findFirst().orElse("未知部门");
    }

    private static String str(Map<String, Object> body, String key) {
        Object v = body.get(key);
        return v == null ? null : String.valueOf(v);
    }

    private static BigDecimal decimal(Map<String, Object> body, String key) {
        BigDecimal d = decimalOrNull(body, key);
        return d == null ? BigDecimal.ZERO : d;
    }

    private static BigDecimal decimalOrNull(Map<String, Object> body, String key) {
        Object v = body.get(key);
        if (v == null || String.valueOf(v).isBlank()) return null;
        return v instanceof BigDecimal bd ? bd : new BigDecimal(String.valueOf(v));
    }
}
