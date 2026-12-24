/* HR AgentScope Platform · 原生 JS 前端（无构建步骤，SSE 流式交互） */
(() => {
  const $ = (id) => document.getElementById(id);
  const state = {
    role: 'hr_admin', permissionMode: 'ACCEPT_EDITS',
    sessionId: 'web-' + Date.now(), page: 'roster',
    empPage: 1, empSize: 15, departments: [], agents: [],
    controller: null, eventCount: 0,
  };

  const roleLabels = {
    hr_admin: 'HR 管理员', hr_manager: '人事经理', hr_specialist: '人事专员',
    dept_manager: '部门经理', auditor: '审计员', employee: '普通员工'
  };
  const statusLabels = {
    PROBATION: '试用期', ACTIVE: '在职', ON_LEAVE: '休假中',
    TRANSFERRING: '调岗中', OFFBOARDING: '离职交接中', LEFT: '已离职'
  };
  const statusBadge = (s) => {
    const cls = s === 'ACTIVE' ? 'green' : s === 'LEFT' ? 'red' : s === 'PROBATION' ? 'amber' : 'blue';
    return `<span class="badge ${cls}">${statusLabels[s] || s}</span>`;
  };
  const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) =>
    ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));

  // ---------- 轻量 Markdown 渲染（表格 / 标题 / 列表 / 引用 / 代码 / 粗体） ----------
  const mdInline = (s) => esc(s)
    .replace(/`([^`]+)`/g, '<code>$1</code>')
    .replace(/\*\*([^*]+)\*\*/g, '<strong>$1</strong>');
  const mdRow = (line) => line.trim().replace(/^\|/, '').replace(/\|$/, '').split('|').map(c => c.trim());
  function md(source) {
    const lines = String(source ?? '').replace(/\r\n/g, '\n').split('\n');
    const out = [];
    const isTableRow = (l) => /^\s*\|.*\|\s*$/.test(l);
    const isTableSep = (l) => /^\s*\|(\s*:?-{2,}:?\s*\|)+\s*$/.test(l);
    const isBlockStart = (l) => /^(#{1,4}\s|```|>|\s*[-•]\s|\s*\d+\.\s)/.test(l) || isTableRow(l);
    let i = 0, inCode = false, codeBuf = [];
    while (i < lines.length) {
      const line = lines[i];
      if (/^\s*```/.test(line)) {
        if (!inCode) { inCode = true; codeBuf = []; }
        else { inCode = false; out.push(`<pre class="md-code"><code>${esc(codeBuf.join('\n'))}</code></pre>`); }
        i++; continue;
      }
      if (inCode) { codeBuf.push(line); i++; continue; }
      if (isTableRow(line) && i + 1 < lines.length && isTableSep(lines[i + 1])) {
        const head = mdRow(line); i += 2;
        let body = '';
        while (i < lines.length && isTableRow(lines[i])) {
          body += '<tr>' + mdRow(lines[i]).map(c => `<td>${mdInline(c)}</td>`).join('') + '</tr>'; i++;
        }
        out.push(`<div class="md-table-wrap"><table class="md-table"><thead><tr>${head.map(h => `<th>${mdInline(h)}</th>`).join('')}</tr></thead><tbody>${body}</tbody></table></div>`);
        continue;
      }
      const h = /^(#{1,4})\s+(.*)$/.exec(line);
      if (h) {
        const lvl = Math.min(4, h[1].length);
        out.push(`<h${lvl} class="md-h md-h${lvl}">${mdInline(h[2])}</h${lvl}>`);
        i++; continue;
      }
      if (/^\s*[-•]\s+/.test(line)) {
        let items = '';
        while (i < lines.length && /^\s*[-•]\s+/.test(lines[i])) {
          items += `<li>${mdInline(lines[i].replace(/^\s*[-•]\s+/, ''))}</li>`; i++;
        }
        out.push(`<ul class="md-list">${items}</ul>`); continue;
      }
      if (/^\s*\d+\.\s+/.test(line)) {
        let items = '';
        while (i < lines.length && /^\s*\d+\.\s+/.test(lines[i])) {
          items += `<li>${mdInline(lines[i].replace(/^\s*\d+\.\s+/, ''))}</li>`; i++;
        }
        out.push(`<ol class="md-list">${items}</ol>`); continue;
      }
      if (/^>\s?/.test(line)) {
        const buf = [];
        while (i < lines.length && /^>\s?/.test(lines[i])) {
          buf.push(mdInline(lines[i].replace(/^>\s?/, ''))); i++;
        }
        out.push(`<div class="md-quote">${buf.join('<br>')}</div>`); continue;
      }
      if (line.trim() === '') { i++; continue; }
      const para = [];
      while (i < lines.length && lines[i].trim() !== '' && !isBlockStart(lines[i])) {
        para.push(mdInline(lines[i])); i++;
      }
      if (para.length) out.push(`<p class="md-p">${para.join('<br>')}</p>`); else i++;
    }
    if (inCode) out.push(`<pre class="md-code"><code>${esc(codeBuf.join('\n'))}</code></pre>`);
    return out.join('');
  }

  // 工具中文名与风险说明（用于 HITL 确认弹窗展示）
  const TOOL_INFO = {
    hr_employee_delete: { label: '删除员工档案', desc: '不可逆操作：从花名册中删除员工档案', risk: true },
    hr_offboarding: { label: '办理离职', desc: '将员工状态置为已离职，同时写入异动前后快照与审计日志', risk: true },
    hr_employee_update: { label: '修改员工档案', desc: '修改员工岗位、薪资等敏感字段', risk: true },
    hr_salary_summary: { label: '薪酬汇总', desc: '读取并汇总薪酬成本数据（敏感字段）', risk: true },
    hr_policy_delete: { label: '删除制度文档', desc: '从制度知识库移除文档并重建 RAG 索引', risk: true },
    hr_permission_update: { label: '更新权限策略', desc: '修改角色工具权限策略（影响全平台授权）', risk: true },
    hr_roster_stats: { label: '花名册统计', desc: '统计总人数、部门分布与状态分布（只读）' },
    hr_policy_retrieve: { label: '制度检索', desc: '从制度知识库检索条款（只读）' },
  };
  const toast = (msg) => {
    const el = document.createElement('div');
    el.className = 'toast-item'; el.textContent = msg;
    $('toast').appendChild(el);
    setTimeout(() => el.remove(), 3600);
  };

  async function api(path, options = {}) {
    const headers = {
      'Content-Type': 'application/json',
      'X-HR-Role': state.role,
      'X-HR-Permission-Mode': state.permissionMode,
      ...(options.headers || {})
    };
    const res = await fetch(path, { ...options, headers });
    const json = await res.json().catch(() => ({ code: res.status, message: res.statusText }));
    if (!res.ok || json.code !== 0) {
      throw new Error(json.message || `请求失败 (${res.status})`);
    }
    return json.data;
  }

  /** POST/GET SSE 解析：兼容 event:TYPE + data:{...} 格式 */
  async function sse(path, body, onEvent, onComplete) {
    const controller = new AbortController();
    state.controller = controller;
    const headers = {
      'Content-Type': 'application/json', 'Accept': 'text/event-stream',
      'X-HR-Role': state.role, 'X-HR-Permission-Mode': state.permissionMode
    };
    try {
      const res = await fetch(path, { method: 'POST', headers, body: JSON.stringify(body || {}), signal: controller.signal });
      if (!res.ok) throw new Error('SSE 连接失败: ' + res.status);
      const reader = res.body.getReader();
      const decoder = new TextDecoder('utf-8');
      let buffer = '', eventType = 'MESSAGE';
      while (true) {
        const { done, value } = await reader.read();
        if (done) break;
        buffer += decoder.decode(value, { stream: true });
        const lines = buffer.split(/\r?\n/);
        buffer = lines.pop() || '';
        for (const line of lines) {
          if (line.startsWith('event:')) { eventType = line.slice(6).trim(); continue; }
          if (!line.startsWith('data:')) continue;
          const raw = line.slice(5).trim();
          if (!raw) continue;
          let payload;
          try { payload = JSON.parse(raw); } catch { payload = { message: raw }; }
          const type = payload.type || eventType;
          if (type === 'HEARTBEAT') continue;
          onEvent(type, payload.data || payload);
        }
      }
      onComplete && onComplete();
    } catch (err) {
      if (err.name === 'AbortError') { onEvent('DONE', { aborted: true }); }
      else { onEvent('ERROR', { message: err.message }); toast('错误: ' + err.message); }
    } finally {
      state.controller = null;
    }
  }

  // ==================== 导航与身份 ====================
  const pageMeta = {
    chat: ['智能体对话', 'Gateway 路由 · HarnessAgent / ReActAgent / GraphAgent / LoopAgent · 类型化事件流'],
    roster: ['花名册管理', '员工主数据 CRUD · 分页筛选 · 详情与异动轨迹'],
    lifecycle: ['入转调离', '入职 / 转正 / 调岗 / 离职 · 领域不变式与前后快照'],
    skills: ['Skill 编排', 'MySQL Skill 定义 + Workspace SKILL.md + SkillToolGroup'],
    rag: ['RAG 制度库', 'AgentScope Reader + Qdrant / InMemoryStore · Agentic & Generic'],
    governance: ['权限与审计', 'RBAC 三态权限 ALLOW / ASK / DENY · 全链路工具审计'],
    status: ['架构与状态', 'ReActAgent / HarnessAgent / Memory / Compaction / MCP / Gateway']
  };
  function showPage(name) {
    state.page = name;
    document.querySelectorAll('.nav-item').forEach(b => b.classList.toggle('active', b.dataset.page === name));
    document.querySelectorAll('.page').forEach(p => p.classList.add('hidden'));
    $('page-' + name).classList.remove('hidden');
    $('pageTitle').textContent = pageMeta[name][0];
    $('pageSubtitle').textContent = pageMeta[name][1];
    if (name === 'roster') loadRoster();
    if (name === 'lifecycle') { loadDepartments(); loadEvents(); }
    if (name === 'skills') loadSkills();
    if (name === 'rag') loadRag();
    if (name === 'governance') loadGovernance();
    if (name === 'status') loadStatus();
  }
  document.querySelectorAll('.nav-item').forEach(btn => btn.addEventListener('click', () => showPage(btn.dataset.page)));
  $('roleSelect').addEventListener('change', e => { state.role = e.target.value; toast('身份切换为 ' + roleLabels[state.role]); });
  $('modeSelect').addEventListener('change', e => { state.permissionMode = e.target.value; toast('权限模式: ' + state.permissionMode); });

  // ==================== 弹窗 ====================
  function openModal(title, bodyHtml, footerHtml) {
    $('modalTitle').textContent = title;
    $('modalBody').innerHTML = bodyHtml;
    $('modalFooter').innerHTML = footerHtml || '<button class="btn" onclick="closeModal()">关闭</button>';
    $('modalMask').classList.remove('hidden');
  }
  window.closeModal = () => $('modalMask').classList.add('hidden');
  $('modalClose').addEventListener('click', closeModal);
  $('modalMask').addEventListener('click', (e) => { if (e.target === $('modalMask')) closeModal(); });

  // ==================== 启动加载 ====================
  async function bootstrap() {
    try {
      const status = await api('/api/status');
      $('ragBadge').textContent = 'RAG: ' + status.rag.backend;
      $('storeBadge').textContent = 'State: ' + status.stateStore;
      state.agents = status.agents || [];
      const sel = $('agentSelect');
      sel.innerHTML = Object.entries(status.gateway || {}).map(([id, a]) =>
        `<option value="${esc(id)}">${esc(id)} · ${esc(a.description.slice(0, 22))}</option>`).join('');
      $('architectureMini').innerHTML = `
        <div><b>模型</b>：${esc(status.model)}</div>
        <div><b>状态存储</b>：${esc(status.stateStore)}</div>
        <div><b>记忆</b>：${esc(status.memory.layers)}</div>
        <div><b>压缩</b>：${status.memory.compactionTriggerMessages} 条触发 / 保留 ${status.memory.keepMessages} 条</div>
        <div><b>RAG</b>：${esc(status.rag.backend)} · ${status.rag.chunkCount} 分块</div>
        <div><b>Gateway</b>：${Object.keys(status.gateway || {}).length} 个 Agent</div>`;
      await loadDepartments();
      await loadSessions();
    } catch (e) { toast('初始化失败: ' + e.message); }
  }
  async function loadDepartments() {
    try {
      const data = await api('/api/extended/departments');
      state.departments = data.items || [];
      $('empDept').innerHTML = '<option value="">全部部门</option>' +
        state.departments.map(d => `<option value="${esc(d.id)}">${esc(d.name)}</option>`).join('');
    } catch (e) { toast(e.message); }
  }
  async function loadSessions() {
    try {
      const sessions = await api('/api/sessions');
      $('sessionList').innerHTML = sessions.slice(0, 100).map(s =>
        `<button class="session-item ${s.id === state.sessionId ? 'active' : ''}" data-sid="${esc(s.id)}" title="${esc(s.title || s.id)}（${esc(String(s.updatedAt || '').slice(0, 19))}）">💬 ${esc(s.title || s.id)}</button>`).join('') || '<div style="font-size:11px;color:#64748b">暂无会话</div>';
      document.querySelectorAll('.session-item').forEach(b => b.addEventListener('click', () => {
        state.sessionId = b.dataset.sid;
        $('messages').innerHTML = '';
        loadSessions();
        toast('已切换会话 ' + state.sessionId);
      }));
    } catch (e) {}
  }
  $('newSessionBtn').addEventListener('click', () => {
    state.sessionId = 'web-' + Date.now();
    $('messages').innerHTML = '';
    loadSessions();
    toast('已创建新会话');
  });

  // ==================== 对话与 SSE ====================
  function appendEvent(type, data) {
    const log = $('eventLog');
    const row = document.createElement('div');
    row.className = 'event-row';
    row.innerHTML = `<span class="k">${esc(type)}</span> ${esc(JSON.stringify(data).slice(0, 160))}`;
    log.prepend(row);
    while (log.children.length > 80) log.lastChild.remove();
    $('eventCount').textContent = String(++state.eventCount);
  }
  function addMessage(role, html = '') {
    const div = document.createElement('div');
    div.className = 'msg ' + role;
    div.innerHTML = `<div class="avatar">${role === 'user' ? '我' : 'AI'}</div><div class="bubble">${html}</div>`;
    $('messages').appendChild(div);
    $('messages').scrollTop = $('messages').scrollHeight;
    return div.querySelector('.bubble');
  }
  function confirmModal(replyId, toolCalls) {
    const list = (toolCalls || []).map(tc => {
      const info = TOOL_INFO[tc.name] || {};
      const input = tc.input || {};
      const keys = Object.keys(input);
      const params = keys.length
        ? keys.map(k => `<div class="param-row"><span class="param-key">${esc(k)}</span><span class="param-val">${esc(typeof input[k] === 'object' && input[k] !== null ? JSON.stringify(input[k]) : String(input[k]))}</span></div>`).join('')
        : '<div class="no-params">该工具无需参数（入参为 {}），确认后即可直接执行</div>';
      return `<div class="step"><div class="step-title">⚠️ ${esc(info.label || tc.name)} <span class="mono">(${esc(tc.name)})</span>${info.risk ? '<span class="risk-tag">高风险</span>' : ''}</div>` +
        `<div class="confirm-tool"><div class="tool-desc">${esc(info.desc || 'AgentScope 权限规则（ASK）要求人工确认后才会执行该工具调用')}</div>${params}</div></div>`;
    }).join('');
    openModal('高风险操作需要人工确认（HITL）',
      `<p style="margin-top:0">AgentScope 权限系统已暂停执行，请确认是否允许以下工具调用：</p>${list}`,
      `<button class="btn danger" id="rejectBtn">拒绝</button><button class="btn primary" id="approveBtn">批准执行</button>`);
    const submit = async (approved, btn) => {
      btn.disabled = true;
      try {
        const res = await api('/api/chat/confirm', { method: 'POST', body: JSON.stringify({
          sessionId: state.sessionId, replyId, approved, role: state.role, permissionMode: state.permissionMode
        })});
        if (res && res.ok === false) {
          toast('⚠️ ' + (res.message || '确认未生效，可能是操作已超时或已处理'));
          appendEvent('CONFIRM_SKIPPED', { replyId, approved, message: res.message });
        } else {
          toast(approved ? '已批准，Agent 已恢复执行' : '已拒绝该操作');
          if (res && res.reply) {
            addMessage('assistant', md(res.reply));
          }
          appendEvent('CONFIRM', { replyId, approved, ok: true });
        }
      } catch (e) {
        toast('确认失败: ' + e.message);
        appendEvent('CONFIRM_ERROR', { replyId, approved, message: e.message });
      } finally {
        closeModal();
      }
    };
    $('approveBtn').onclick = () => submit(true, $('approveBtn'));
    $('rejectBtn').onclick = () => submit(false, $('rejectBtn'));
  }

  async function sendChat(text) {
    if (!text.trim()) return;
    addMessage('user', esc(text));
    $('chatInput').value = '';
    const mode = $('chatMode').value;
    const agentId = $('agentSelect').value;
    $('sendBtn').style.display = 'none';
    $('stopBtn').style.display = 'inline-block';
    $('streamState').textContent = 'STREAMING';
    $('streamState').className = 'badge amber';

    const bubble = addMessage('assistant', '<span style="color:var(--muted)">思考与执行中…</span>');
    let started = false, thinking = '', toolCards = new Map(), traceOpen = false, toolSeq = 0;
    const ensureStarted = () => {
      if (!started) { bubble.innerHTML = ''; started = true; }
    };
    /** 解析工具卡片键：优先 toolCallId；缺失时按工具名回流到最近一个未完成的调用，避免重复建卡。 */
    const resolveToolKey = (data, createIfMissing) => {
      if (data.toolCallId) return data.toolCallId;
      for (const [k, c] of toolCards) {
        if (!c.done && data.tool && c.name === data.tool) return k;
      }
      if (!createIfMissing) return data.tool || 'unknown';
      return (data.tool || 'unknown') + '#' + (++toolSeq);
    };
    const toolLabel = (name) => (TOOL_INFO[name] && TOOL_INFO[name].label) || name;
    const prettyOutput = (raw) => {
      if (!raw) return '';
      let text = raw;
      try {
        const t = text.trim();
        if (t.startsWith('{') || t.startsWith('[')) {
          let obj = JSON.parse(t);
          if (typeof obj === 'string') { try { obj = JSON.parse(obj); } catch (e) {} }
          text = JSON.stringify(obj, null, 2);
        }
      } catch (e) { /* 非 JSON 直接按原文展示 */ }
      return text.length > 1400 ? text.slice(0, 1400) + '\n…（已省略其余内容）' : text;
    };
    const render = () => {
      let html = '';
      if (thinking) html += `<div class="thinking">💭 ${esc(thinking.slice(-500))}</div>`;
      html += md(bubble.dataset.text || '');
      const cards = [...toolCards.values()];
      if (cards.length) {
        const running = cards.some(c => !c.done);
        const names = [...new Set(cards.map(c => toolLabel(c.name)))].join(' · ');
        html += `<div class="trace${traceOpen ? ' open' : ''}${running ? ' running' : ''}">` +
          `<button type="button" class="trace-head" data-trace-toggle>` +
          `<span class="trace-dot"></span>` +
          `<span class="trace-title">${running ? '正在执行' : '执行过程'} · ${cards.length} 个工具调用</span>` +
          `<span class="trace-names">${esc(names)}</span>` +
          `<span class="trace-caret">${traceOpen ? '收起 ▴' : '查看详情 ▾'}</span>` +
          `</button>`;
        if (traceOpen) {
          html += '<div class="trace-body">' + cards.map(c =>
            `<div class="trace-item"><div class="trace-item-head">` +
            `<span class="trace-name">🔧 ${esc(toolLabel(c.name))}</span>` +
            `<span class="trace-tool mono">${esc(c.name)}</span>` +
            `<span class="trace-state">${c.done ? '已完成' : '执行中…'}</span></div>` +
            (c.output ? `<pre class="trace-pre">${esc(prettyOutput(c.output))}</pre>` : '') +
            `</div>`).join('') + '</div>';
        }
        html += '</div>';
      }
      bubble.innerHTML = html;
      const toggle = bubble.querySelector('[data-trace-toggle]');
      if (toggle) toggle.onclick = () => { traceOpen = !traceOpen; render(); };
      $('messages').scrollTop = $('messages').scrollHeight;
    };

    const body = { message: text, mode: mode === 'collaborate' ? 'gateway' : mode,
      agentId, sessionId: state.sessionId, role: state.role, permissionMode: state.permissionMode,
      userId: 'u_hr_admin', displayName: roleLabels[state.role], departmentId: 'D001' };
    const endpoint = mode === 'collaborate' ? '/api/collaborate/stream' : '/api/chat/stream';
    if (mode === 'collaborate') body.task = text;

    await sse(endpoint, body, (type, data) => {
      appendEvent(type, data);
      if (type === 'TEXT_DELTA' && data.delta) {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + data.delta;
        render();
      } else if (type === 'THINKING_DELTA' && data.delta) {
        ensureStarted(); thinking += data.delta; render();
      } else if (type === 'TOOL_START') {
        ensureStarted();
        const key = resolveToolKey(data, true);
        if (!toolCards.has(key)) toolCards.set(key, { name: data.tool, output: '', done: false });
        render();
      } else if (type === 'TOOL_RESULT') {
        const key = resolveToolKey(data, true);
        const card = toolCards.get(key) || { name: data.tool, output: '', done: false };
        if (data.delta) card.output += data.delta;
        if (data.done) card.done = true;
        toolCards.set(key, card);
        render();
      } else if (type === 'CONFIRM_REQUIRED') {
        confirmModal(data.replyId, data.toolCalls);
      } else if (type === 'SUBAGENT_EXPOSED') {
        toast('子 Agent 已暴露: ' + data.subagentId);
      } else if (type === 'ERROR') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + '\n\n⚠️ ' + data.message;
        render();
      } else if (type === 'ROUTE' && data.phase) {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n\n【${data.phase} · ${data.agentId}】\n`;
        render();
      } else if (type === 'GRAPH_START') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n\n**【GraphAgent】启动 · 入口节点：\`${data.entry}\`**\n`;
        render();
      } else if (type === 'GRAPH_NODE' && data.status === 'START') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n**▶ 图节点 · ${data.label}** \`${data.type}\`\n`;
        render();
      } else if (type === 'GRAPH_EDGE') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n↳ 条件边：\`${data.from}\` → \`${data.to}\`${data.label ? '（' + data.label + '）' : ''}\n`;
        render();
      } else if (type === 'GRAPH_END') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n**【GraphAgent】结束 · 状态 ${data.status} · 路径：${data.path}**\n\n`;
        render();
      } else if (type === 'LOOP_START') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n\n**【LoopAgent】启动 · 最多 ${data.maxIterations} 轮迭代**\n`;
        render();
      } else if (type === 'LOOP_ITERATION' && data.status === 'START') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n**🔄 第 ${data.iteration} / ${data.maxIterations} 轮迭代**\n`;
        render();
      } else if (type === 'LOOP_EVALUATE') {
        ensureStarted();
        if (data.retry) {
          bubble.dataset.text = (bubble.dataset.text || '') + `\n↻ 质量门禁未通过，进入第 ${data.nextIteration} 轮定向修订：${data.feedback || ''}\n`;
        } else {
          const issues = (data.issues || []).join('；');
          bubble.dataset.text = (bubble.dataset.text || '') + `\n> 质量门禁：${data.score} 分 · ${data.done ? '通过 ✅' : '未通过：' + issues}\n`;
        }
        render();
      } else if (type === 'LOOP_END') {
        ensureStarted();
        bubble.dataset.text = (bubble.dataset.text || '') + `\n**【LoopAgent】结束 · 共 ${data.iterations} 轮 · 状态 ${data.status}**\n\n`;
        render();
      }
    }, () => {
      if (!started) bubble.innerHTML = '<span style="color:var(--muted)">（无文本内容，请查看右侧 SSE 事件流）</span>';
      else {
        let changed = false;
        for (const c of toolCards.values()) { if (!c.done) { c.done = true; changed = true; } }
        if (changed) render();
      }
    });

    $('sendBtn').style.display = 'inline-block';
    $('stopBtn').style.display = 'none';
    $('streamState').textContent = 'READY';
    $('streamState').className = 'badge purple';
    loadSessions();
  }
  $('sendBtn').addEventListener('click', () => sendChat($('chatInput').value));
  $('chatInput').addEventListener('keydown', e => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); sendChat($('chatInput').value); } });
  $('stopBtn').addEventListener('click', () => state.controller && state.controller.abort());
  $('clearChatBtn').addEventListener('click', () => { $('messages').innerHTML = ''; $('eventLog').innerHTML = ''; });
  document.querySelectorAll('#quickPrompts .chip').forEach(c => c.addEventListener('click', () => sendChat(c.textContent)));

  // ==================== 花名册 ====================
  async function loadRoster() {
    try {
      const stats = await api('/api/stats');
      $('rosterStats').innerHTML = `
        <div class="stat"><div class="label">花名册总人数</div><div class="value">${stats.total}</div></div>
        <div class="stat"><div class="label">在职 / 试用期</div><div class="value">${(stats.byStatus.ACTIVE || 0) + (stats.byStatus.PROBATION || 0)}</div></div>
        <div class="stat"><div class="label">部门数量</div><div class="value">${Object.keys(stats.byDepartment || {}).length}</div></div>
        <div class="stat"><div class="label">已离职</div><div class="value">${stats.byStatus.LEFT || 0}</div></div>`;
      const qs = new URLSearchParams({ page: state.empPage, size: state.empSize });
      if ($('empKeyword').value) qs.set('keyword', $('empKeyword').value);
      if ($('empDept').value) qs.set('departmentId', $('empDept').value);
      if ($('empStatus').value) qs.set('status', $('empStatus').value);
      const data = await api('/api/employees?' + qs);
      $('empTotal').textContent = `共 ${data.total} 条`;
      $('pageIndicator').textContent = `${data.page} / ${Math.max(1, Math.ceil(data.total / data.size))}`;
      $('empTableBody').innerHTML = data.items.map(e => `
        <tr>
          <td class="mono">${esc(e.employeeNo)}</td>
          <td><b>${esc(e.name)}</b></td>
          <td>${esc(e.departmentName)}</td>
          <td>${esc(e.position)}</td>
          <td>${esc(e.jobLevel)}</td>
          <td>${statusBadge(e.status)}</td>
          <td>${esc(e.hireDate)}</td>
          <td>${(e.leaveAnnualTotal - e.leaveAnnualUsed)} 天</td>
          <td class="actions">
            <button class="btn sm" data-detail="${esc(e.id)}">详情</button>
            <button class="btn sm" data-edit="${esc(e.id)}">编辑</button>
            <button class="btn sm" data-offboard="${esc(e.id)}">离职</button>
          </td>
        </tr>`).join('') || '<tr><td colspan="9" class="empty">暂无数据</td></tr>';
      $('empTableBody').querySelectorAll('[data-detail]').forEach(b => b.onclick = () => showEmployee(b.dataset.detail));
      $('empTableBody').querySelectorAll('[data-edit]').forEach(b => b.onclick = () => editEmployee(b.dataset.edit));
      $('empTableBody').querySelectorAll('[data-offboard]').forEach(b => b.onclick = () => quickOffboard(b.dataset.offboard));
    } catch (e) { toast('加载花名册失败: ' + e.message); }
  }
  $('searchEmpBtn').addEventListener('click', () => { state.empPage = 1; loadRoster(); });
  $('prevPage').addEventListener('click', () => { if (state.empPage > 1) { state.empPage--; loadRoster(); } });
  $('nextPage').addEventListener('click', () => { state.empPage++; loadRoster(); });
  async function showEmployee(id) {
    try {
      const e = await api('/api/employees/' + id);
      const events = (e.events || []).map(ev => `<div class="step"><b>${esc(ev.eventType)}</b> · ${esc(ev.effectiveDate)} · ${esc(ev.operatorName)}<div class="step-out">${esc(ev.reason || '')}</div></div>`).join('');
      openModal('员工档案 · ' + e.name + ' (' + e.employeeNo + ')',
        `<div class="grid-2" style="font-size:12.5px">
          <div>部门：<b>${esc(e.departmentName)}</b></div><div>岗位：<b>${esc(e.position)} / ${esc(e.jobLevel)}</b></div>
          <div>状态：${statusBadge(e.status)}</div><div>入职：${esc(e.hireDate)}</div>
          <div>转正：${esc(e.regularDate || '待转正')}</div><div>办公地：${esc(e.location)}</div>
          <div>手机：${esc(e.phone)}</div><div>邮箱：${esc(e.email)}</div>
          <div>年假剩余：${e.annualLeaveRemaining} 天</div><div>薪资：${e.salaryMonthly !== undefined ? '¥' + e.salaryMonthly : '无权限查看（已脱敏）'}</div>
        </div><h4 style="margin:16px 0 8px">异动流水</h4><div class="steps">${events || '<div class="empty">暂无异动</div>'}</div>`);
    } catch (err) { toast(err.message); }
  }
  function empForm(e = {}) {
    return `
      <div class="grid-2">
        <div class="field"><label>姓名 *</label><input class="input" name="name" value="${esc(e.name || '')}" /></div>
        <div class="field"><label>部门 *</label><select class="select" name="departmentId">${state.departments.map(d => `<option value="${esc(d.id)}" ${d.id === e.departmentId ? 'selected' : ''}>${esc(d.name)}</option>`).join('')}</select></div>
        <div class="field"><label>岗位 *</label><input class="input" name="position" value="${esc(e.position || '')}" /></div>
        <div class="field"><label>职级</label><input class="input" name="jobLevel" value="${esc(e.jobLevel || 'P6')}" /></div>
        <div class="field"><label>入职日期</label><input class="input" name="hireDate" value="${esc(e.hireDate || '')}" placeholder="yyyy-MM-dd" /></div>
        <div class="field"><label>手机号</label><input class="input" name="phone" value="${esc(e.phone || '')}" /></div>
        <div class="field"><label>邮箱</label><input class="input" name="email" value="${esc(e.email || '')}" /></div>
        <div class="field"><label>月薪（受权限保护）</label><input class="input" name="salaryMonthly" value="${esc(e.salaryMonthly || '')}" /></div>
      </div>`;
  }
  function readModalForm() {
    const obj = {};
    $('modalBody').querySelectorAll('[name]').forEach(el => { if (el.value !== '') obj[el.name] = el.value; });
    return obj;
  }
  $('createEmpBtn').addEventListener('click', () => {
    openModal('新增员工 / 办理入职', empForm(), '<button class="btn" onclick="closeModal()">取消</button><button class="btn primary" id="saveEmpBtn">保存</button>');
    $('saveEmpBtn').onclick = async () => {
      try { const r = await api('/api/employees', { method: 'POST', body: JSON.stringify(readModalForm()) });
        closeModal(); toast('入职成功，工号 ' + r.employeeNo); loadRoster(); }
      catch (e) { toast(e.message); }
    };
  });
  async function editEmployee(id) {
    try {
      const e = await api('/api/employees/' + id);
      openModal('编辑员工档案 · ' + e.employeeNo, empForm(e), '<button class="btn" onclick="closeModal()">取消</button><button class="btn primary" id="saveEmpBtn">保存</button>');
      $('saveEmpBtn').onclick = async () => {
        try { await api('/api/employees/' + id, { method: 'PUT', body: JSON.stringify(readModalForm()) });
          closeModal(); toast('档案已更新'); loadRoster(); }
        catch (err) { toast(err.message); }
      };
    } catch (err) { toast(err.message); }
  }
  async function quickOffboard(id) {
    openModal('办理离职 · ' + id, `<div class="field"><label>最后工作日</label><input class="input" name="effectiveDate" value="${new Date().toISOString().slice(0, 10)}" /></div>
      <div class="field"><label>离职原因 *</label><input class="input" name="reason" placeholder="如：个人发展" /></div>`,
      '<button class="btn" onclick="closeModal()">取消</button><button class="btn danger" id="doOffboard">确认离职</button>');
    $('doOffboard').onclick = async () => {
      try { await api('/api/employees/' + id + '/offboard', { method: 'POST', body: JSON.stringify(readModalForm()) });
        closeModal(); toast('离职办理完成，已写入异动流水'); loadRoster(); }
      catch (e) { toast(e.message); }
    };
  }

  // ==================== 入转调离 ====================
  $('formOnboarding').innerHTML = `
    <div class="grid-2">
      <div class="field"><label>姓名 *</label><input class="input" name="name" placeholder="张小明" /></div>
      <div class="field"><label>部门 *</label><select class="select" name="departmentId">${state.departments.map(d => `<option value="${esc(d.id)}">${esc(d.name)}</option>`).join('')}</select></div>
      <div class="field"><label>岗位 *</label><input class="input" name="position" placeholder="高级Java工程师" /></div>
      <div class="field"><label>职级</label><input class="input" name="jobLevel" value="P6" /></div>
      <div class="field"><label>入职日期</label><input class="input" name="hireDate" value="${new Date().toISOString().slice(0, 10)}" /></div>
      <div class="field"><label>手机号</label><input class="input" name="phone" /></div>
    </div>
    <button class="btn primary" id="onboardSubmit">办理入职（自动分配工号）</button>`;
  $('onboardSubmit').addEventListener('click', async () => {
    const obj = {};
    $('formOnboarding').querySelectorAll('[name]').forEach(el => { if (el.value) obj[el.name] = el.value; });
    try { const r = await api('/api/employees', { method: 'POST', body: JSON.stringify(obj) });
      toast('入职成功：' + r.name + ' · ' + r.employeeNo); loadEvents(); }
    catch (e) { toast(e.message); }
  });
  const lcForms = {
    regularize: `<div class="field"><label>转正日期</label><input class="input" name="regularDate" value="${new Date().toISOString().slice(0, 10)}" /></div>
                 <div class="field"><label>转正说明</label><input class="input" name="reason" value="试用期考核合格" /></div>`,
    transfer: `<div class="field"><label>目标部门</label><select class="select" name="departmentId">${state.departments.map(d => `<option value="${esc(d.id)}">${esc(d.name)}</option>`).join('')}</select></div>
               <div class="field"><label>目标岗位</label><input class="input" name="position" placeholder="后端架构师" /></div>
               <div class="field"><label>目标职级</label><input class="input" name="jobLevel" value="P7" /></div>
               <div class="field"><label>调岗原因</label><input class="input" name="reason" value="业务发展需要" /></div>`,
    offboard: `<div class="field"><label>最后工作日</label><input class="input" name="effectiveDate" value="${new Date().toISOString().slice(0, 10)}" /></div>
               <div class="field"><label>离职原因</label><input class="input" name="reason" value="个人职业发展" /></div>`
  };
  function renderLcDynamic() { $('lcDynamic').innerHTML = lcForms[$('lcAction').value] || ''; }
  $('lcAction').addEventListener('change', renderLcDynamic);
  $('lcSubmit').addEventListener('click', async () => {
    const id = $('lcEmployeeId').value.trim();
    if (!id) return toast('请填写员工工号或 ID');
    const obj = {};
    $('lcDynamic').querySelectorAll('[name]').forEach(el => { if (el.value) obj[el.name] = el.value; });
    const action = $('lcAction').value;
    try {
      await api(`/api/employees/${id}/${action}`, { method: 'POST', body: JSON.stringify(obj) });
      toast(action + ' 办理成功'); loadEvents();
    } catch (e) { toast(e.message); }
  });
  async function loadEvents() {
    try {
      const events = await api('/api/events/recent?limit=30');
      $('eventTableBody').innerHTML = events.map(ev => `
        <tr><td>${esc(String(ev.createdAt || '').slice(0, 19))}</td><td class="mono">${esc(ev.employeeNo)}</td>
        <td><span class="badge blue">${esc(ev.eventType)}</span></td><td>${esc(ev.operatorName)}</td>
        <td>${esc(ev.reason)}</td><td class="mono">${esc(JSON.stringify(ev.beforeSnapshot || {}).slice(0, 90))}</td>
        <td class="mono">${esc(JSON.stringify(ev.afterSnapshot || {}).slice(0, 90))}</td></tr>`).join('')
        || '<tr><td colspan="7" class="empty">暂无异动流水</td></tr>';
    } catch (e) { $('eventTableBody').innerHTML = '<tr><td colspan="7" class="empty">加载失败</td></tr>'; }
  }

  // ==================== Skill 编排 ====================
  async function loadSkills() {
    try {
      const skills = await api('/api/skills');
      $('skillList').innerHTML = skills.map(s => `
        <div class="step" style="margin-bottom:8px">
          <div class="step-title">${esc(s.name)} <span class="badge purple">${esc(s.id)}</span></div>
          <div style="font-size:12px;color:var(--muted)">${esc(s.description)}</div>
          <div style="font-size:11px;color:var(--primary);margin-top:4px">权限：${esc(s.permissionRequired)} · 步骤：${(s.steps || []).length}</div>
        </div>`).join('') || '<div class="empty">暂无 Skill</div>';
      $('skillSelect').innerHTML = skills.map(s => `<option value="${esc(s.id)}">${esc(s.name)} (${esc(s.id)})</option>`).join('');
    } catch (e) { toast(e.message); }
  }
  $('runSkillBtn').addEventListener('click', () => {
    const skillId = $('skillSelect').value;
    if (!skillId) return;
    $('skillSteps').innerHTML = '';
    let params = {};
    try { params = JSON.parse($('skillParams').value || '{}'); } catch { return toast('参数 JSON 格式错误'); }
    params.sessionId = state.sessionId; params.role = state.role; params.permissionMode = state.permissionMode;
    sse(`/api/skills/${encodeURIComponent(skillId)}/execute/stream`, params, (type, data) => {
      appendEvent(type, data);
      if (type === 'SKILL_STEP') {
        const div = document.createElement('div');
        div.className = 'step';
        div.innerHTML = `<div class="step-title">${esc(data.step || data.status)} <span class="badge ${data.status === 'DENIED' ? 'red' : data.status === 'SUCCESS' ? 'green' : 'blue'}">${esc(data.status)}</span></div>
          <div class="mono" style="color:var(--muted)">${esc(data.tool || data.skillName || '')}</div>
          ${data.output ? `<div class="step-out">${esc(data.output.slice(0, 900))}</div>` : ''}
          ${data.reason ? `<div class="step-out" style="color:var(--danger)">${esc(data.reason)}</div>` : ''}`;
        $('skillSteps').appendChild(div);
      } else if (type === 'ERROR') toast('Skill 执行失败: ' + data.message);
      else if (type === 'DONE') toast('Skill 编排完成，共 ' + data.steps + ' 步');
    });
  });

  // ==================== RAG ====================
  async function loadRag() {
    try {
      const s = await api('/api/rag/status');
      $('ragBackend').textContent = s.backend + ' · ' + s.embeddingModel;
      $('ragStatus').innerHTML = `<b>向量库</b>：${esc(s.backend)} &nbsp;|&nbsp; <b>Embedding</b>：${esc(s.embeddingModel)} (${s.dimensions} 维) &nbsp;|&nbsp; <b>分块</b>：${s.chunkCount} &nbsp;|&nbsp; <b>制度文档</b>：${s.policyCount} &nbsp;|&nbsp; <b>模式</b>：${esc(s.ragModes)}`;
      const docs = await api('/api/rag/policies');
      $('policyTableBody').innerHTML = docs.map(d => `
        <tr><td class="mono">${esc(d.id)}</td><td><b>${esc(d.title)}</b></td><td>${esc(d.category)}</td><td>${esc(d.version)}</td>
        <td class="actions"><button class="btn sm" data-view="${esc(d.id)}">查看</button><button class="btn sm" data-del="${esc(d.id)}">删除</button></td></tr>`).join('');
      $('policyTableBody').querySelectorAll('[data-view]').forEach(b => b.onclick = () => {
        const d = docs.find(x => x.id === b.dataset.view);
        openModal(d.title, `<pre style="white-space:pre-wrap;font-size:12px">${esc(d.content)}</pre>`);
      });
      $('policyTableBody').querySelectorAll('[data-del]').forEach(b => b.onclick = async () => {
        if (!confirm('确认删除制度 ' + b.dataset.del + '？')) return;
        try { await api('/api/rag/policies/' + b.dataset.del, { method: 'DELETE' }); toast('已删除并重建索引'); loadRag(); }
        catch (e) { toast(e.message); }
      });
    } catch (e) { toast(e.message); }
  }
  $('ragRetrieveBtn').addEventListener('click', async () => {
    try {
      const hits = await api('/api/rag/retrieve', { method: 'POST', body: JSON.stringify({ query: $('ragQuery').value, limit: 4 }) });
      $('ragResults').innerHTML = hits.map((h, i) => `
        <div class="step" style="margin-bottom:8px"><div class="step-title">#${i + 1} ${esc(h.title)} <span class="badge blue">score ${Number(h.score || 0).toFixed(3)}</span></div>
        <div style="font-size:11px;color:var(--muted)">${esc(h.category)} · v${esc(h.version)}</div>
        <div class="step-out">${esc(h.content.slice(0, 400))}</div></div>`).join('') || '<div class="empty">未检索到相关条款</div>';
    } catch (e) { toast(e.message); }
  });
  $('ragReindexBtn').addEventListener('click', async () => {
    try { await api('/api/rag/retrieve', { method: 'POST', body: JSON.stringify({ query: '入职', limit: 1 }) }); toast('向量索引状态已刷新'); loadRag(); } catch (e) { toast(e.message); }
  });
  $('addPolicyBtn').addEventListener('click', () => {
    openModal('新增制度文档（同步写入向量库）', `
      <div class="field"><label>标题</label><input class="input" name="title" /></div>
      <div class="field"><label>分类</label><input class="input" name="category" value="入转调离" /></div>
      <div class="field"><label>版本</label><input class="input" name="version" value="1.0" /></div>
      <div class="field"><label>正文（Markdown）</label><textarea class="textarea" name="content" rows="8"></textarea></div>`,
      '<button class="btn" onclick="closeModal()">取消</button><button class="btn primary" id="savePolicyBtn">保存并索引</button>');
    $('savePolicyBtn').onclick = async () => {
      try { await api('/api/rag/policies', { method: 'POST', body: JSON.stringify(readModalForm()) });
        closeModal(); toast('已保存并完成向量索引'); loadRag(); }
      catch (e) { toast(e.message); }
    };
  });

  // ==================== 权限与审计 ====================
  async function loadGovernance() {
    try {
      const policies = await api('/api/permissions');
      const roles = [...new Set(policies.map(p => p.roleCode))];
      $('permRole').innerHTML = '<option value="">全部角色</option>' + roles.map(r => `<option value="${esc(r)}">${esc(r)}</option>`).join('');
      $('permTableBody').innerHTML = policies.map(p => `
        <tr><td>${esc(p.roleCode)}</td><td class="mono">${esc(p.toolName)}</td>
        <td><span class="badge ${p.decision === 'DENY' ? 'red' : p.decision === 'ASK' ? 'amber' : 'green'}">${esc(p.decision)}</span></td>
        <td>${esc(p.description || '')}</td>
        <td><button class="btn sm" data-delperm="${esc(p.id)}">删除</button></td></tr>`).join('');
      $('permTableBody').querySelectorAll('[data-delperm]').forEach(b => b.onclick = async () => {
        try { await api('/api/permissions/' + b.dataset.delperm, { method: 'DELETE' }); toast('策略已删除'); loadGovernance(); }
        catch (e) { toast(e.message); }
      });
      await loadAudits();
    } catch (e) { toast(e.message); }
  }
  async function loadAudits() {
    try {
      const qs = new URLSearchParams({ limit: '60' });
      if ($('auditTool').value) qs.set('toolName', $('auditTool').value);
      const logs = await api('/api/audits?' + qs);
      $('auditTableBody').innerHTML = logs.map(l => `
        <tr><td>${esc(String(l.createdAt).slice(11, 19))}</td><td class="mono">${esc(l.toolName)}</td>
        <td><span class="badge ${l.decision === 'DENY' ? 'red' : l.decision === 'ASK' ? 'amber' : 'green'}">${esc(l.decision)}</span></td>
        <td>${esc(l.userId)}</td><td>${l.costMs} ms</td></tr>`).join('') || '<tr><td colspan="5" class="empty">暂无审计记录</td></tr>';
    } catch (e) { toast(e.message); }
  }
  $('refreshAuditBtn').addEventListener('click', loadAudits);
  $('auditFilterBtn').addEventListener('click', loadAudits);
  $('addPermBtn').addEventListener('click', async () => {
    try {
      await api('/api/permissions', { method: 'POST', body: JSON.stringify({
        roleCode: $('permRole').value || 'HR_SPECIALIST', toolName: $('permTool').value,
        decision: $('permDecision').value, description: '前端新增策略'
      })});
      toast('策略已保存'); loadGovernance();
    } catch (e) { toast(e.message); }
  });

  // ==================== 架构状态 ====================
  async function loadStatus() {
    try {
      const s = await api('/api/status');
      $('statusContent').innerHTML = `
        <div class="grid-4" style="margin-bottom:16px">
          <div class="stat"><div class="label">Agent 实例</div><div class="value">${s.agents.length}</div></div>
          <div class="stat"><div class="label">RAG 分块</div><div class="value">${s.rag.chunkCount}</div></div>
          <div class="stat"><div class="label">状态后端</div><div class="value" style="font-size:16px">${esc(s.stateStore)}</div></div>
          <div class="stat"><div class="label">MCP 已连接</div><div class="value">${s.mcp.connected}</div></div>
        </div>
        <div class="card" style="margin-bottom:16px"><div class="card-header"><h2>AgentScope Java 2.0 能力覆盖</h2></div><div class="card-body grid-3">
          ${[
            ['ReActAgent', '推理 → 工具 → 观察主循环 + Agentic RAG', 'blue'],
            ['HarnessAgent', 'Workspace / 双层记忆 / 压缩 / Skill / 子Agent / PlanMode', 'purple'],
            ['记忆管理', s.memory.layers, 'green'],
            ['上下文压缩', `${s.memory.compactionTriggerMessages} 条触发 / 保留 ${s.memory.keepMessages} / 卸载 ${s.memory.evictionMaxResultChars} 字符`, 'amber'],
            ['RAG', `${s.rag.backend} · ${s.rag.embeddingModel} · ${s.rag.ragModes}`, 'blue'],
            ['MCP', `${s.mcp.configured} 配置 / ${s.mcp.connected} 连接 · stdio / SSE / Streamable HTTP`, 'purple'],
            ['Skill 编排', '四层 Skill 合成 + SkillToolGroup + MySQL SkillRepository', 'green'],
            ['权限控制', 'RBAC + ALLOW/ASK/DENY + ToolCall 装饰器 + HITL', 'red'],
            ['多智能体', 'SubagentDeclaration / agent_spawn / Gateway 路由 / Planner-Executor-Reviewer', 'blue'],
            ['GraphAgent', '节点 + 条件边有向图：意图路由 → 工具/子智能体节点 → 汇聚渲染，共享状态 + 环路上限', 'green'],
            ['LoopAgent', '迭代循环：草稿 → 质量门禁评分 → 定向修订 → 复评，直到通过或达到最大轮次', 'amber'],
            ['Gateway & SSE', 'GatewayBootstrap + ChatUiChannel + 类型化 AgentEvent → SSE', 'purple']
          ].map(([k, v, c]) => `<div class="step"><div class="step-title"><span class="badge ${c}">${esc(k)}</span></div><div style="font-size:12px;color:var(--muted);margin-top:4px">${esc(v)}</div></div>`).join('')}
        </div></div>
        ${s.orchestration ? `<div class="card" style="margin-bottom:16px"><div class="card-header"><h2>GraphAgent 图拓扑 · LoopAgent 循环拓扑</h2></div><div class="card-body grid-2">
          <div>
            <div class="step-title" style="margin-bottom:8px"><span class="badge green">GraphAgent</span> ${esc(s.orchestration.graph.name)}（入口 ${esc(s.orchestration.graph.entry)} · 最大步数 ${s.orchestration.graph.maxSteps}）</div>
            ${s.orchestration.graph.nodes.map(n => `<div class="step" style="margin-bottom:6px"><b>${n.entry ? '🚩 ' : ''}${esc(n.label)}</b> <span class="mono">${esc(n.id)}</span> <span class="badge blue">${esc(n.type)}</span><div style="font-size:11.5px;color:var(--muted)">${esc(n.description)}</div></div>`).join('')}
            <div style="font-size:11.5px;color:var(--muted);margin-top:8px">条件边：${s.orchestration.graph.edges.map(e => `<span class="mono">${esc(e.from)}→${esc(e.to)}</span>${e.label ? '（' + esc(e.label) + '）' : ''}`).join(' ｜ ')}</div>
          </div>
          <div>
            <div class="step-title" style="margin-bottom:8px"><span class="badge amber">LoopAgent</span> ${esc(s.orchestration.loop.name)}（最多 ${s.orchestration.loop.maxIterations} 轮）</div>
            ${s.orchestration.loop.steps.map(st => `<div class="step" style="margin-bottom:6px"><b>${esc(st.label)}</b> <span class="mono">${esc(st.id)}</span> <span class="badge purple">${esc(st.type)}</span><div style="font-size:11.5px;color:var(--muted)">${esc(st.description)}</div></div>`).join('')}
            <div class="step" style="margin-bottom:6px"><b>质量门禁评估器</b> <span class="badge red">evaluator</span><div style="font-size:11.5px;color:var(--muted)">内容完整性 / 数据表格 / 制度出处 / 下一步建议 四个维度打分，未通过则带 feedback 进入下一轮修订</div></div>
          </div>
        </div></div>` : ''}
        <div class="card"><div class="card-header"><h2>已注册 Agent（Gateway 路由 + 编排智能体）</h2></div><div class="table-wrap"><table>
          <thead><tr><th>ID</th><th>名称</th><th>架构</th><th>描述</th><th>能力开关</th></tr></thead>
          <tbody>${s.agents.map(a => `<tr><td class="mono">${esc(a.agentId)}</td><td>${esc(a.name)}</td><td>${esc(a.architecture)}</td>
            <td>${esc(a.description)}</td><td class="mono">${a.streaming ? 'SSE ' : ''}${a.memoryEnabled ? 'Memory ' : ''}${a.compactionEnabled ? 'Compaction ' : ''}${a.ragEnabled ? 'RAG ' : ''}${a.skillEnabled ? 'Skill ' : ''}${a.subagentEnabled ? 'Subagent ' : ''}${a.gatewayManaged ? 'Gateway' : ''}</td></tr>`).join('')}</tbody>
        </table></div></div>`;
    } catch (e) { $('statusContent').textContent = '加载失败: ' + e.message; }
  }

  renderLcDynamic();
  bootstrap();
  showPage('chat');
})();
