package com.hr.agent.domain.employee;

public enum EmploymentType {
    FULL_TIME("正式合同"),
    INTERN("实习"),
    CONTRACTOR("外包/劳务");

    private final String label;

    EmploymentType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static EmploymentType from(String value) {
        if (value == null || value.isBlank()) {
            return FULL_TIME;
        }
        for (EmploymentType type : values()) {
            if (type.name().equalsIgnoreCase(value) || type.label.equals(value)) {
                return type;
            }
        }
        return FULL_TIME;
    }
}
