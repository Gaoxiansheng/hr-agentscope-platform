package com.hr.agent.domain.employment;

import com.hr.agent.common.BizException;
import com.hr.agent.common.HrUserContext;
import com.hr.agent.domain.employee.Employee;
import com.hr.agent.domain.employee.EmployeeRepository;
import com.hr.agent.domain.employee.EmploymentType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 入转调离领域服务：保证状态迁移与异动流水在同一业务边界内完成。
 */
public class EmploymentDomainService {

    private final EmployeeRepository employeeRepository;
    private final EmploymentEventRepository eventRepository;

    public EmploymentDomainService(EmployeeRepository employeeRepository, EmploymentEventRepository eventRepository) {
        this.employeeRepository = employeeRepository;
        this.eventRepository = eventRepository;
    }

    public Employee onboarding(String name, String departmentId, String departmentName, String position,
                               String jobLevel, EmploymentType employmentType, String hireDate,
                               String phone, String email, BigDecimal salaryMonthly, String location,
                               String managerId, HrUserContext operator) {
        String employeeNo = employeeRepository.nextEmployeeNo();
        Employee employee = Employee.onboarding(UUID.randomUUID().toString().replace("-", "").substring(0, 16),
                employeeNo, name, departmentId, departmentName, position, jobLevel, employmentType,
                hireDate == null ? LocalDate.now().toString() : hireDate, phone, email, salaryMonthly,
                location, managerId);
        Employee saved = employeeRepository.save(employee);
        eventRepository.save(EmploymentEvent.of(uid(), saved.getId(), saved.getEmployeeNo(),
                EmploymentEvent.Type.ONBOARDING, Map.of(), saved.toSnapshot(), "新入职登记",
                operator.userId(), operator.displayName(), saved.getHireDate()));
        return saved;
    }

    public Employee regularize(String employeeId, String regularDate, String reason, HrUserContext operator) {
        Employee employee = require(employeeId);
        Map<String, Object> before = employee.toSnapshot();
        employee.regularize(regularDate == null ? LocalDate.now().toString() : regularDate);
        Employee saved = employeeRepository.save(employee);
        eventRepository.save(EmploymentEvent.of(uid(), saved.getId(), saved.getEmployeeNo(),
                EmploymentEvent.Type.REGULARIZATION, before, saved.toSnapshot(), reason,
                operator.userId(), operator.displayName(), regularDate));
        return saved;
    }

    public Employee transfer(String employeeId, String departmentId, String departmentName, String position,
                             String jobLevel, String managerId, BigDecimal newSalary, String effectiveDate,
                             String reason, HrUserContext operator) {
        Employee employee = require(employeeId);
        Map<String, Object> before = employee.toSnapshot();
        employee.transfer(departmentId, departmentName, position, jobLevel, managerId, newSalary, effectiveDate);
        Employee saved = employeeRepository.save(employee);
        eventRepository.save(EmploymentEvent.of(uid(), saved.getId(), saved.getEmployeeNo(),
                EmploymentEvent.Type.TRANSFER, before, saved.toSnapshot(), reason,
                operator.userId(), operator.displayName(), effectiveDate));
        return saved;
    }

    public Employee offboard(String employeeId, String effectiveDate, String reason, HrUserContext operator) {
        Employee employee = require(employeeId);
        Map<String, Object> before = employee.toSnapshot();
        employee.offboard(reason);
        Employee saved = employeeRepository.save(employee);
        eventRepository.save(EmploymentEvent.of(uid(), saved.getId(), saved.getEmployeeNo(),
                EmploymentEvent.Type.OFFBOARDING, before, saved.toSnapshot(), reason,
                operator.userId(), operator.displayName(), effectiveDate == null ? LocalDate.now().toString() : effectiveDate));
        return saved;
    }

    public Employee updateProfile(String employeeId, String name, String phone, String email, String position,
                                  String jobLevel, String location, BigDecimal salaryMonthly, String remark,
                                  HrUserContext operator) {
        Employee employee = require(employeeId);
        Map<String, Object> before = employee.toSnapshot();
        employee.updateProfile(name, phone, email, position, jobLevel, location, salaryMonthly, remark);
        Employee saved = employeeRepository.save(employee);
        eventRepository.save(EmploymentEvent.of(uid(), saved.getId(), saved.getEmployeeNo(),
                EmploymentEvent.Type.PROFILE_UPDATE, before, saved.toSnapshot(), "档案信息更新",
                operator.userId(), operator.displayName(), LocalDate.now().toString()));
        return saved;
    }

    public void delete(String employeeId, String reason, HrUserContext operator) {
        Employee employee = require(employeeId);
        if (employee.getStatus().isInService()) {
            throw BizException.conflict("在职员工不允许物理删除，请先办理离职流程");
        }
        eventRepository.save(EmploymentEvent.of(uid(), employee.getId(), employee.getEmployeeNo(),
                EmploymentEvent.Type.OFFBOARDING, employee.toSnapshot(), Map.of("deleted", true),
                "删除档案: " + reason, operator.userId(), operator.displayName(), LocalDate.now().toString()));
        employeeRepository.deleteById(employeeId);
    }

    public List<EmploymentEvent> history(String employeeId) {
        return eventRepository.findByEmployeeId(employeeId);
    }

    private Employee require(String employeeId) {
        return employeeRepository.findById(employeeId)
                .orElseThrow(() -> BizException.notFound("员工不存在: " + employeeId));
    }

    private static String uid() {
        return "EV" + UUID.randomUUID().toString().replace("-", "").substring(0, 14);
    }
}
