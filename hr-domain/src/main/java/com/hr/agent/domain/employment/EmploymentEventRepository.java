package com.hr.agent.domain.employment;

import java.util.List;

public interface EmploymentEventRepository {
    EmploymentEvent save(EmploymentEvent event);
    List<EmploymentEvent> findByEmployeeId(String employeeId);
    List<EmploymentEvent> findRecent(int limit);
}
