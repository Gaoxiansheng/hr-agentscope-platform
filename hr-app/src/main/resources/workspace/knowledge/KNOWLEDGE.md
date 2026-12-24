# 领域知识入口

本目录存放静态领域参考资料，内容在每次推理时按预算注入 `<knowledge_context>`。
结构化制度条款（可检索原文）由 `hr_policy_document` 表经 Reader 分块后写入 Qdrant / InMemoryStore，
Agent 通过 `hr_policy_retrieve` 或 AgentScope 内置 `retrieve_knowledge` 工具按需检索。

## 关键术语
- 花名册：hr_employee，员工主数据聚合根。
- 异动流水：hr_employment_event，记录入转调离前后快照与操作人。
- 三态权限：ALLOW（放行）/ ASK（人工审批）/ DENY（拒绝）。
- 分层 Skill：workspace/skills/*/SKILL.md + MySQL hr_skill_definition + SkillToolGroup 按需激活。
