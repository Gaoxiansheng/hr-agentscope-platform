package com.hr.agent.domain.employee;

/**
 * 花名册员工生命周期状态（限界上下文核心值对象）。
 */
public enum EmployeeStatus {
    PROBATION("试用期"),
    ACTIVE("在职"),
    ON_LEAVE("休假中"),
    TRANSFERRING("调岗中"),
    OFFBOARDING("离职交接中"),
    LEFT("已离职");

    private final String label;

    EmployeeStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public boolean isInService() {
        return this != LEFT;
    }

    public static EmployeeStatus from(String value) {
        if (value == null || value.isBlank()) {
            return PROBATION;
        }
        for (EmployeeStatus status : values()) {
            if (status.name().equalsIgnoreCase(value) || status.label.equals(value)) {
                return status;
            }
        }
        throw new IllegalArgumentException("未知员工状态: " + value);
    }
}
