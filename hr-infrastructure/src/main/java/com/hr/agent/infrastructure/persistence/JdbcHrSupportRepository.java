package com.hr.agent.infrastructure.persistence;

import com.hr.agent.domain.employee.HrSupportRecords.Candidate;
import com.hr.agent.domain.employee.HrSupportRecords.Department;
import com.hr.agent.domain.employee.HrSupportRecords.HrSupportRepository;
import com.hr.agent.domain.employee.HrSupportRecords.LeaveRequest;
import com.hr.agent.domain.employee.HrSupportRecords.PerformanceReview;
import com.hr.agent.domain.employee.HrSupportRecords.TrainingPlan;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Repository
public class JdbcHrSupportRepository implements HrSupportRepository {

    private final JdbcTemplate jdbc;

    public JdbcHrSupportRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Department> findDepartments() {
        // leader_id 存的是员工 ID（如 E1002），联表解析出姓名，避免前端/答复里直接显示工号
        String sql = "SELECT d.id, d.name, d.parent_id, d.leader_id, d.headcount_budget, e.name AS leader_name "
                + "FROM hr_department d LEFT JOIN hr_employee e ON e.id = d.leader_id ORDER BY d.id";
        return jdbc.queryForList(sql).stream()
                .map(r -> new Department(RowSupport.str(r, "id"), RowSupport.str(r, "name"),
                        RowSupport.str(r, "parent_id"), RowSupport.str(r, "leader_id"),
                        RowSupport.str(r, "leader_name"),
                        RowSupport.num(r, "headcount_budget"))).toList();
    }

    @Override
    public List<Candidate> findCandidates(String stage) {
        String sql = "SELECT * FROM hr_candidate" + (stage == null || stage.isBlank() ? "" : " WHERE stage = ?") + " ORDER BY created_at DESC";
        List<Map<String, Object>> rows = stage == null || stage.isBlank()
                ? jdbc.queryForList(sql) : jdbc.queryForList(sql, stage);
        return rows.stream().map(r -> new Candidate(RowSupport.str(r, "id"), RowSupport.str(r, "name"),
                RowSupport.str(r, "phone"), RowSupport.str(r, "email"), RowSupport.str(r, "position"),
                RowSupport.str(r, "department_id"), RowSupport.str(r, "stage"), RowSupport.str(r, "source"),
                RowSupport.str(r, "interviewer"), RowSupport.decimal(r, "expected_salary"),
                RowSupport.str(r, "remark"))).toList();
    }

    @Override
    public Candidate saveCandidate(Candidate c) {
        jdbc.update("""
                INSERT INTO hr_candidate (id, name, phone, email, position, department_id, stage, source,
                  interviewer, expected_salary, remark, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,NOW())
                """,
                c.id() == null ? Ids.next("C") : c.id(), c.name(), c.phone(), c.email(), c.position(),
                c.departmentId(), c.stage() == null ? "SCREENING" : c.stage(), c.source(), c.interviewer(),
                c.expectedSalary(), c.remark());
        return c;
    }

    @Override
    public List<LeaveRequest> findLeaveRequests(String employeeId, String status) {
        StringBuilder sql = new StringBuilder("SELECT * FROM hr_leave_request WHERE 1=1");
        List<Object> args = new ArrayList<>();
        if (employeeId != null && !employeeId.isBlank()) { sql.append(" AND employee_id = ?"); args.add(employeeId); }
        if (status != null && !status.isBlank()) { sql.append(" AND status = ?"); args.add(status); }
        sql.append(" ORDER BY created_at DESC");
        return jdbc.queryForList(sql.toString(), args.toArray()).stream()
                .map(r -> new LeaveRequest(RowSupport.str(r, "id"), RowSupport.str(r, "employee_id"),
                        RowSupport.str(r, "employee_name"), RowSupport.str(r, "leave_type"),
                        RowSupport.str(r, "start_date"), RowSupport.str(r, "end_date"),
                        RowSupport.decimal(r, "days"), RowSupport.str(r, "reason"),
                        RowSupport.str(r, "status"), RowSupport.str(r, "approver"))).toList();
    }

    @Override
    public LeaveRequest saveLeaveRequest(LeaveRequest r) {
        jdbc.update("""
                INSERT INTO hr_leave_request (id, employee_id, employee_name, leave_type, start_date, end_date,
                  days, reason, status, approver, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,NOW())
                """,
                r.id() == null ? Ids.next("LV") : r.id(), r.employeeId(), r.employeeName(), r.leaveType(),
                r.startDate(), r.endDate(), r.days(), r.reason(),
                r.status() == null ? "PENDING" : r.status(), r.approver());
        return r;
    }

    @Override
    public boolean approveLeaveRequest(String id, String approver) {
        return jdbc.update("UPDATE hr_leave_request SET status='APPROVED', approver=? WHERE id=?", approver, id) > 0;
    }

    @Override
    public List<PerformanceReview> findPerformanceReviews(String employeeId) {
        String sql = "SELECT * FROM hr_performance_review" + (employeeId == null || employeeId.isBlank() ? "" : " WHERE employee_id = ?") + " ORDER BY period DESC";
        List<Map<String, Object>> rows = employeeId == null || employeeId.isBlank()
                ? jdbc.queryForList(sql) : jdbc.queryForList(sql, employeeId);
        return rows.stream().map(r -> new PerformanceReview(RowSupport.str(r, "id"), RowSupport.str(r, "employee_id"),
                RowSupport.str(r, "employee_name"), RowSupport.str(r, "period"), RowSupport.decimal(r, "score"),
                RowSupport.str(r, "grade"), RowSupport.str(r, "reviewer"), RowSupport.str(r, "comment"))).toList();
    }

    @Override
    public PerformanceReview savePerformanceReview(PerformanceReview r) {
        jdbc.update("""
                INSERT INTO hr_performance_review (id, employee_id, employee_name, period, score, grade, reviewer, comment, created_at)
                VALUES (?,?,?,?,?,?,?,?,NOW())
                """, r.id() == null ? Ids.next("PR") : r.id(), r.employeeId(), r.employeeName(), r.period(),
                r.score(), r.grade(), r.reviewer(), r.comment());
        return r;
    }

    @Override
    public List<TrainingPlan> findTrainingPlans(String employeeId) {
        String sql = "SELECT * FROM hr_training_plan" + (employeeId == null || employeeId.isBlank() ? "" : " WHERE employee_id = ?") + " ORDER BY planned_date DESC";
        List<Map<String, Object>> rows = employeeId == null || employeeId.isBlank()
                ? jdbc.queryForList(sql) : jdbc.queryForList(sql, employeeId);
        return rows.stream().map(r -> new TrainingPlan(RowSupport.str(r, "id"), RowSupport.str(r, "employee_id"),
                RowSupport.str(r, "employee_name"), RowSupport.str(r, "course_name"),
                RowSupport.str(r, "planned_date"), RowSupport.str(r, "status"))).toList();
    }

    @Override
    public TrainingPlan saveTrainingPlan(TrainingPlan p) {
        jdbc.update("""
                INSERT INTO hr_training_plan (id, employee_id, employee_name, course_name, planned_date, status, created_at)
                VALUES (?,?,?,?,?,?,NOW())
                """, p.id() == null ? Ids.next("TR") : p.id(), p.employeeId(), p.employeeName(),
                p.courseName(), p.plannedDate(), p.status() == null ? "PLANNED" : p.status());
        return p;
    }

    @Override
    public Map<String, Object> payrollSummary() {
        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT department_name, COUNT(*) AS headcount, SUM(salary_monthly) AS monthly_total FROM hr_employee WHERE status <> 'LEFT' GROUP BY department_name");
        BigDecimal grand = BigDecimal.ZERO;
        for (Map<String, Object> row : rows) {
            grand = grand.add(RowSupport.decimal(row, "monthly_total"));
        }
        result.put("departments", rows);
        result.put("monthlyTotal", grand);
        result.put("annualEstimate", grand.multiply(BigDecimal.valueOf(12)));
        return result;
    }
}
