package com.hr.agent.domain.employee;

import com.hr.agent.common.PageResult;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 花名册仓储端口（依赖倒置：DDD 领域层定义，基础设施层实现）。 */
public interface EmployeeRepository {

    Optional<Employee> findById(String id);

    Optional<Employee> findByEmployeeNo(String employeeNo);

    PageResult<Employee> findPage(int page, int size, String keyword, String departmentId, String status);

    List<Employee> findByDepartment(String departmentId);

    long count();

    Map<String, Long> countByDepartment();

    Map<String, Long> countByStatus();

    String nextEmployeeNo();

    Employee save(Employee employee);

    boolean deleteById(String id);

    List<Employee> findAll();
}
