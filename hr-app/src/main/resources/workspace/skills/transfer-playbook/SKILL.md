---
name: transfer-playbook
description: 员工调岗协同技能。检查编制与制度、执行调岗异动、生成交接清单与生效说明。
---

# 员工调岗协同

## 步骤
1. `hr_roster_stats` 检查目标部门当前人数与编制。
2. `hr_policy_retrieve(query="员工转正与调岗管理办法")` 获取审批与生效日规则。
3. `hr_employee_get` 读取调岗前完整快照。
4. `hr_transfer` 执行调岗（写入前后快照到异动流水）。
5. `hr_employment_history` 复核异动记录完整性。

## 约束
- 跨部门调岗需双部门负责人审批；已离职员工禁止调岗。
