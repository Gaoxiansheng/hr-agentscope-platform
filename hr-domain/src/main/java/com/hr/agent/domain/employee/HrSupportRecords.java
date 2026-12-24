package com.hr.agent.domain.employee;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * 人事拓展场景的领域模型：组织架构、招聘、请假、绩效、培训。
 */
public final class HrSupportRecords {

    private HrSupportRecords() {}

    public record Department(String id, String name, String parentId, String leaderId, String leaderName, int headcountBudget) {}

    public record Candidate(String id, String name, String phone, String email, String position,
                            String departmentId, String stage, String source, String interviewer,
                            BigDecimal expectedSalary, String remark) {}

    public record LeaveRequest(String id, String employeeId, String employeeName, String leaveType,
                               String startDate, String endDate, BigDecimal days, String reason,
                               String status, String approver) {}

    public record PerformanceReview(String id, String employeeId, String employeeName, String period,
                                    BigDecimal score, String grade, String reviewer, String comment) {}

    public record TrainingPlan(String id, String employeeId, String employeeName, String courseName,
                               String plannedDate, String status) {}

    /** 拓展场景仓储端口。 */
    public interface HrSupportRepository {
        List<Department> findDepartments();
        List<Candidate> findCandidates(String stage);
        Candidate saveCandidate(Candidate candidate);
        List<LeaveRequest> findLeaveRequests(String employeeId, String status);
        LeaveRequest saveLeaveRequest(LeaveRequest request);
        boolean approveLeaveRequest(String id, String approver);
        List<PerformanceReview> findPerformanceReviews(String employeeId);
        PerformanceReview savePerformanceReview(PerformanceReview review);
        List<TrainingPlan> findTrainingPlans(String employeeId);
        TrainingPlan saveTrainingPlan(TrainingPlan plan);
        Map<String, Object> payrollSummary();
    }
}
