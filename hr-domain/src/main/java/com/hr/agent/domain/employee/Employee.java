package com.hr.agent.domain.employee;

import com.hr.agent.common.BizException;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 员工聚合根：封装花名册不变式与入转调离状态迁移。
 * 所有状态变更必须通过领域方法，禁止直接 setter 修改 status。
 */
public class Employee {

    private String id;
    private String employeeNo;
    private String name;
    private String gender;
    private String birthDate;
    private String idCardMasked;
    private String phone;
    private String email;
    private String departmentId;
    private String departmentName;
    private String position;
    private String jobLevel;
    private EmploymentType employmentType;
    private EmployeeStatus status;
    private String hireDate;
    private String regularDate;
    private String contractEndDate;
    private String managerId;
    private String location;
    private BigDecimal salaryMonthly;
    private String socialSecurityCity;
    private int leaveAnnualTotal;
    private int leaveAnnualUsed;
    private String remark;
    private int version;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public Employee() {
    }

    /** 入职工厂方法：由领域服务分配工号后创建试用期/在职员工。 */
    public static Employee onboarding(String id, String employeeNo, String name, String departmentId,
                                      String departmentName, String position, String jobLevel,
                                      EmploymentType employmentType, String hireDate, String phone,
                                      String email, BigDecimal salaryMonthly, String location,
                                      String managerId) {
        if (name == null || name.isBlank()) {
            throw BizException.badRequest("员工姓名不能为空");
        }
        if (departmentId == null || departmentId.isBlank()) {
            throw BizException.badRequest("部门不能为空");
        }
        Employee e = new Employee();
        e.id = id;
        e.employeeNo = employeeNo;
        e.name = name.trim();
        e.gender = "未知";
        e.idCardMasked = "****************";
        e.phone = phone;
        e.email = email;
        e.departmentId = departmentId;
        e.departmentName = departmentName;
        e.position = position == null ? "待定" : position;
        e.jobLevel = jobLevel == null ? "P5" : jobLevel;
        e.employmentType = employmentType == null ? EmploymentType.FULL_TIME : employmentType;
        e.status = e.employmentType == EmploymentType.INTERN ? EmployeeStatus.ACTIVE : EmployeeStatus.PROBATION;
        e.hireDate = hireDate;
        e.salaryMonthly = salaryMonthly == null ? BigDecimal.ZERO : salaryMonthly;
        e.location = location == null ? "上海" : location;
        e.managerId = managerId;
        e.socialSecurityCity = e.location;
        e.leaveAnnualTotal = 5;
        e.leaveAnnualUsed = 0;
        e.remark = "";
        e.version = 0;
        LocalDateTime now = LocalDateTime.now();
        e.createdAt = now;
        e.updatedAt = now;
        return e;
    }

    /** 更新基础档案（不允许直接改状态/工号）。 */
    public void updateProfile(String name, String phone, String email, String position, String jobLevel,
                              String location, BigDecimal salaryMonthly, String remark) {
        assertModifiable();
        if (name != null && !name.isBlank()) this.name = name.trim();
        if (phone != null) this.phone = phone;
        if (email != null) this.email = email;
        if (position != null && !position.isBlank()) this.position = position;
        if (jobLevel != null && !jobLevel.isBlank()) this.jobLevel = jobLevel;
        if (location != null && !location.isBlank()) this.location = location;
        if (salaryMonthly != null) this.salaryMonthly = salaryMonthly;
        if (remark != null) this.remark = remark;
        touch();
    }

    /** 转正：仅试用期员工可转正。 */
    public void regularize(String regularDate) {
        if (this.status != EmployeeStatus.PROBATION) {
            throw BizException.conflict("只有试用期员工可以转正，当前状态: " + this.status.label());
        }
        this.status = EmployeeStatus.ACTIVE;
        this.regularDate = regularDate;
        this.leaveAnnualTotal = Math.max(this.leaveAnnualTotal, 10);
        touch();
    }

    /** 调岗：变更部门、岗位、职级、汇报线，可带调薪。 */
    public void transfer(String departmentId, String departmentName, String position,
                         String jobLevel, String managerId, BigDecimal newSalary, String effectiveDate) {
        assertModifiable();
        if (departmentId != null && !departmentId.isBlank()) this.departmentId = departmentId;
        if (departmentName != null && !departmentName.isBlank()) this.departmentName = departmentName;
        if (position != null && !position.isBlank()) this.position = position;
        if (jobLevel != null && !jobLevel.isBlank()) this.jobLevel = jobLevel;
        if (managerId != null) this.managerId = managerId;
        if (newSalary != null && newSalary.compareTo(BigDecimal.ZERO) > 0) this.salaryMonthly = newSalary;
        this.status = EmployeeStatus.ACTIVE;
        touch();
    }

    /** 离职：记录状态，冻结花名册修改。 */
    public void offboard(String reason) {
        if (this.status == EmployeeStatus.LEFT) {
            throw BizException.conflict("员工已离职，不能重复办理离职");
        }
        this.status = EmployeeStatus.LEFT;
        this.remark = (this.remark == null ? "" : this.remark + " | ") + "离职原因: " + (reason == null ? "未填写" : reason);
        touch();
    }

    public void markTransferring() {
        assertModifiable();
        this.status = EmployeeStatus.TRANSFERRING;
        touch();
    }

    private void assertModifiable() {
        if (this.status == EmployeeStatus.LEFT) {
            throw BizException.conflict("已离职员工档案只读，不能修改");
        }
    }

    public void touch() {
        this.version++;
        this.updatedAt = LocalDateTime.now();
    }

    /** 转为审计快照（保留完整字段）。 */
    public Map<String, Object> toSnapshot() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("employeeNo", employeeNo);
        m.put("name", name);
        m.put("departmentId", departmentId);
        m.put("departmentName", departmentName);
        m.put("position", position);
        m.put("jobLevel", jobLevel);
        m.put("status", status == null ? null : status.name());
        m.put("hireDate", hireDate);
        m.put("regularDate", regularDate);
        m.put("salaryMonthly", salaryMonthly);
        m.put("leaveAnnualTotal", leaveAnnualTotal);
        m.put("leaveAnnualUsed", leaveAnnualUsed);
        return m;
    }

    /** 面向大模型/前端的脱敏视图：非授权角色隐藏薪资与证件号。 */
    public Map<String, Object> toMaskedView(boolean includeSalary) {
        Map<String, Object> m = toSnapshot();
        m.put("gender", gender);
        m.put("phone", phone);
        m.put("email", email);
        m.put("employmentType", employmentType == null ? null : employmentType.name());
        m.put("contractEndDate", contractEndDate);
        m.put("managerId", managerId);
        m.put("location", location);
        m.put("socialSecurityCity", socialSecurityCity);
        m.put("idCardMasked", idCardMasked);
        m.put("remark", remark);
        m.put("updatedAt", updatedAt == null ? null : updatedAt.toString());
        if (!includeSalary) {
            m.remove("salaryMonthly");
        }
        return m;
    }

    // ---- Getters / Setters（供持久化适配器重建聚合）----
    public String getId() { return id; }
    public void setId(String id) { this.id = id; }
    public String getEmployeeNo() { return employeeNo; }
    public void setEmployeeNo(String employeeNo) { this.employeeNo = employeeNo; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getGender() { return gender; }
    public void setGender(String gender) { this.gender = gender; }
    public String getBirthDate() { return birthDate; }
    public void setBirthDate(String birthDate) { this.birthDate = birthDate; }
    public String getIdCardMasked() { return idCardMasked; }
    public void setIdCardMasked(String idCardMasked) { this.idCardMasked = idCardMasked; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public String getDepartmentId() { return departmentId; }
    public void setDepartmentId(String departmentId) { this.departmentId = departmentId; }
    public String getDepartmentName() { return departmentName; }
    public void setDepartmentName(String departmentName) { this.departmentName = departmentName; }
    public String getPosition() { return position; }
    public void setPosition(String position) { this.position = position; }
    public String getJobLevel() { return jobLevel; }
    public void setJobLevel(String jobLevel) { this.jobLevel = jobLevel; }
    public EmploymentType getEmploymentType() { return employmentType; }
    public void setEmploymentType(EmploymentType employmentType) { this.employmentType = employmentType; }
    public EmployeeStatus getStatus() { return status; }
    public void setStatus(EmployeeStatus status) { this.status = status; }
    public String getHireDate() { return hireDate; }
    public void setHireDate(String hireDate) { this.hireDate = hireDate; }
    public String getRegularDate() { return regularDate; }
    public void setRegularDate(String regularDate) { this.regularDate = regularDate; }
    public String getContractEndDate() { return contractEndDate; }
    public void setContractEndDate(String contractEndDate) { this.contractEndDate = contractEndDate; }
    public String getManagerId() { return managerId; }
    public void setManagerId(String managerId) { this.managerId = managerId; }
    public String getLocation() { return location; }
    public void setLocation(String location) { this.location = location; }
    public BigDecimal getSalaryMonthly() { return salaryMonthly; }
    public void setSalaryMonthly(BigDecimal salaryMonthly) { this.salaryMonthly = salaryMonthly; }
    public String getSocialSecurityCity() { return socialSecurityCity; }
    public void setSocialSecurityCity(String socialSecurityCity) { this.socialSecurityCity = socialSecurityCity; }
    public int getLeaveAnnualTotal() { return leaveAnnualTotal; }
    public void setLeaveAnnualTotal(int leaveAnnualTotal) { this.leaveAnnualTotal = leaveAnnualTotal; }
    public int getLeaveAnnualUsed() { return leaveAnnualUsed; }
    public void setLeaveAnnualUsed(int leaveAnnualUsed) { this.leaveAnnualUsed = leaveAnnualUsed; }
    public String getRemark() { return remark; }
    public void setRemark(String remark) { this.remark = remark; }
    public int getVersion() { return version; }
    public void setVersion(int version) { this.version = version; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
