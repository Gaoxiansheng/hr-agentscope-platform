package com.hr.agent.infrastructure.persistence;

import com.hr.agent.common.PageResult;
import com.hr.agent.domain.employee.Employee;
import com.hr.agent.domain.employee.EmployeeRepository;
import com.hr.agent.domain.employee.EmployeeStatus;
import com.hr.agent.domain.employee.EmploymentType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class JdbcEmployeeRepository implements EmployeeRepository {

    private static final String BASE = "SELECT * FROM hr_employee";
    private final JdbcTemplate jdbc;

    public JdbcEmployeeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Employee> findById(String id) {
        List<Map<String, Object>> rows = jdbc.queryForList(BASE + " WHERE id = ?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(map(rows.get(0)));
    }

    @Override
    public Optional<Employee> findByEmployeeNo(String employeeNo) {
        List<Map<String, Object>> rows = jdbc.queryForList(BASE + " WHERE employee_no = ?", employeeNo);
        return rows.isEmpty() ? Optional.empty() : Optional.of(map(rows.get(0)));
    }

    @Override
    public PageResult<Employee> findPage(int page, int size, String keyword, String departmentId, String status) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (keyword != null && !keyword.isBlank()) {
            where.append(" AND (name LIKE ? OR employee_no LIKE ? OR position LIKE ? OR email LIKE ?)");
            String kw = "%" + keyword.trim() + "%";
            args.addAll(List.of(kw, kw, kw, kw));
        }
        if (departmentId != null && !departmentId.isBlank()) {
            where.append(" AND department_id = ?");
            args.add(departmentId);
        }
        if (status != null && !status.isBlank()) {
            where.append(" AND status = ?");
            args.add(EmployeeStatus.from(status).name());
        }
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM hr_employee" + where, Long.class, args.toArray());
        int safePage = Math.max(1, page);
        int safeSize = Math.min(Math.max(1, size), 200);
        String sql = BASE + where + " ORDER BY employee_no ASC LIMIT ? OFFSET ?";
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(safeSize);
        pageArgs.add((safePage - 1) * safeSize);
        List<Employee> items = jdbc.queryForList(sql, pageArgs.toArray()).stream().map(this::map).toList();
        return PageResult.of(items, total == null ? 0 : total, safePage, safeSize);
    }

    @Override
    public List<Employee> findByDepartment(String departmentId) {
        return jdbc.queryForList(BASE + " WHERE department_id = ? ORDER BY employee_no", departmentId)
                .stream().map(this::map).toList();
    }

    @Override
    public long count() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM hr_employee", Long.class);
        return n == null ? 0 : n;
    }

    @Override
    public Map<String, Long> countByDepartment() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT department_name, COUNT(*) AS cnt FROM hr_employee GROUP BY department_name ORDER BY cnt DESC")) {
            result.put(RowSupport.str(row, "department_name"), RowSupport.longNum(row, "cnt"));
        }
        return result;
    }

    @Override
    public Map<String, Long> countByStatus() {
        Map<String, Long> result = new LinkedHashMap<>();
        for (Map<String, Object> row : jdbc.queryForList(
                "SELECT status, COUNT(*) AS cnt FROM hr_employee GROUP BY status ORDER BY cnt DESC")) {
            result.put(RowSupport.str(row, "status"), RowSupport.longNum(row, "cnt"));
        }
        return result;
    }

    @Override
    public String nextEmployeeNo() {
        String max = jdbc.queryForObject("SELECT MAX(employee_no) FROM hr_employee WHERE employee_no LIKE 'E%'", String.class);
        int seq = 0;
        if (max != null && max.length() > 1) {
            try {
                seq = Integer.parseInt(max.substring(1));
            } catch (NumberFormatException ignored) {
                seq = 0;
            }
        }
        return String.format("E%04d", seq + 1);
    }

    @Override
    public Employee save(Employee e) {
        LocalDateTime now = LocalDateTime.now();
        if (e.getCreatedAt() == null) e.setCreatedAt(now);
        e.setUpdatedAt(now);
        int updated = jdbc.update("""
                UPDATE hr_employee SET name=?, gender=?, birth_date=?, id_card_masked=?, phone=?, email=?,
                  department_id=?, department_name=?, position=?, job_level=?, employment_type=?, status=?,
                  hire_date=?, regular_date=?, contract_end_date=?, manager_id=?, location=?, salary_monthly=?,
                  social_security_city=?, leave_annual_total=?, leave_annual_used=?, remark=?, version=?, updated_at=?
                WHERE id=?
                """,
                e.getName(), e.getGender(), e.getBirthDate(), e.getIdCardMasked(), e.getPhone(), e.getEmail(),
                e.getDepartmentId(), e.getDepartmentName(), e.getPosition(), e.getJobLevel(),
                e.getEmploymentType() == null ? "FULL_TIME" : e.getEmploymentType().name(),
                e.getStatus() == null ? "PROBATION" : e.getStatus().name(),
                e.getHireDate(), e.getRegularDate(), e.getContractEndDate(), e.getManagerId(), e.getLocation(),
                e.getSalaryMonthly(), e.getSocialSecurityCity(), e.getLeaveAnnualTotal(), e.getLeaveAnnualUsed(),
                e.getRemark(), e.getVersion(), e.getUpdatedAt(), e.getId());
        if (updated == 0) {
            jdbc.update("""
                    INSERT INTO hr_employee (id, employee_no, name, gender, birth_date, id_card_masked, phone, email,
                      department_id, department_name, position, job_level, employment_type, status, hire_date,
                      regular_date, contract_end_date, manager_id, location, salary_monthly, social_security_city,
                      leave_annual_total, leave_annual_used, remark, version, created_at, updated_at)
                    VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,
                    e.getId(), e.getEmployeeNo(), e.getName(), e.getGender(), e.getBirthDate(), e.getIdCardMasked(),
                    e.getPhone(), e.getEmail(), e.getDepartmentId(), e.getDepartmentName(), e.getPosition(),
                    e.getJobLevel(), e.getEmploymentType() == null ? "FULL_TIME" : e.getEmploymentType().name(),
                    e.getStatus() == null ? "PROBATION" : e.getStatus().name(), e.getHireDate(), e.getRegularDate(),
                    e.getContractEndDate(), e.getManagerId(), e.getLocation(), e.getSalaryMonthly(),
                    e.getSocialSecurityCity(), e.getLeaveAnnualTotal(), e.getLeaveAnnualUsed(), e.getRemark(),
                    e.getVersion(), e.getCreatedAt(), e.getUpdatedAt());
        }
        return e;
    }

    @Override
    public boolean deleteById(String id) {
        return jdbc.update("DELETE FROM hr_employee WHERE id = ?", id) > 0;
    }

    @Override
    public List<Employee> findAll() {
        return jdbc.queryForList(BASE + " ORDER BY employee_no").stream().map(this::map).toList();
    }

    private Employee map(Map<String, Object> row) {
        Employee e = new Employee();
        e.setId(RowSupport.str(row, "id"));
        e.setEmployeeNo(RowSupport.str(row, "employee_no"));
        e.setName(RowSupport.str(row, "name"));
        e.setGender(RowSupport.str(row, "gender"));
        e.setBirthDate(RowSupport.str(row, "birth_date"));
        e.setIdCardMasked(RowSupport.str(row, "id_card_masked"));
        e.setPhone(RowSupport.str(row, "phone"));
        e.setEmail(RowSupport.str(row, "email"));
        e.setDepartmentId(RowSupport.str(row, "department_id"));
        e.setDepartmentName(RowSupport.str(row, "department_name"));
        e.setPosition(RowSupport.str(row, "position"));
        e.setJobLevel(RowSupport.str(row, "job_level"));
        e.setEmploymentType(EmploymentType.from(RowSupport.str(row, "employment_type")));
        e.setStatus(EmployeeStatus.from(RowSupport.str(row, "status")));
        e.setHireDate(RowSupport.str(row, "hire_date"));
        e.setRegularDate(RowSupport.str(row, "regular_date"));
        e.setContractEndDate(RowSupport.str(row, "contract_end_date"));
        e.setManagerId(RowSupport.str(row, "manager_id"));
        e.setLocation(RowSupport.str(row, "location"));
        e.setSalaryMonthly(RowSupport.decimal(row, "salary_monthly"));
        e.setSocialSecurityCity(RowSupport.str(row, "social_security_city"));
        e.setLeaveAnnualTotal(RowSupport.num(row, "leave_annual_total"));
        e.setLeaveAnnualUsed(RowSupport.num(row, "leave_annual_used"));
        e.setRemark(RowSupport.str(row, "remark"));
        e.setVersion(RowSupport.num(row, "version"));
        e.setCreatedAt(RowSupport.time(row, "created_at"));
        e.setUpdatedAt(RowSupport.time(row, "updated_at"));
        return e;
    }
}
