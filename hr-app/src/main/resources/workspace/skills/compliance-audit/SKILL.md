---
name: compliance-audit
description: 月度人事合规审计技能。扫描试用期超期、合同到期、敏感字段访问与高风险工具调用。
---

# 月度人事合规审计

> 加载本 Skill 会自动激活 `compliance-tools` SkillToolGroup，暴露 `hr_audit_query` 与 `hr_salary_summary`。

## 步骤
1. `hr_employee_query(size=200)` 扫描全量花名册。
2. 检查试用期超过法定上限、合同即将到期、年假结余异常。
3. `hr_audit_query` 检索 DENIED / ASK 决策与高风险工具调用。
4. 授权角色可调用 `hr_salary_summary` 生成部门人力成本汇总。
5. 输出合规风险清单与整改建议。
