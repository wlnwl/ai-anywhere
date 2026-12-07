import { t } from './i18n';

// Catalog IDs, order and display names from stablyai/orca v1.4.294,
// src/shared/bots/bot-template-catalog and src/renderer/src/i18n/locales/zh.json.
// Copyright (c) 2026 Lovecast Inc., MIT (web/public/licenses/orca.txt).
export const orcaBotPresetGroups = [
  { id: 'coding', label: t('编程', 'Coding') },
  { id: 'releases', label: t('发布与 CI', 'Releases & CI') },
  { id: 'support', label: t('支持与分诊', 'Support & triage') },
  { id: 'planning', label: t('规划与文档', 'Planning & docs') },
  { id: 'ops', label: t('运维', 'Ops') },
  { id: 'personal', label: t('个人助理', 'Personal assistant') },
] as const;

export const orcaBotPresets = [
  {
    id: 'pr-review',
    group: 'coding',
    name: t('PR 评审', 'Pull request review'),
    description: t('按文件和行列出改动的风险与遗漏的测试。', 'Review a diff for risky changes and missing tests.'),
    instructions: t(
      '阅读指定 PR 的 diff 和测试，先说明改动要解决什么问题。逐项标出有证据的行为回归和缺少的测试，给出文件、行号、触发条件及可验证的修正建议。把评审意见发在当前会话，向 GitHub 发布前请项目负责人确认。',
      'Review the supplied PR diff and tests in light of the intended behavior. Rank findings by impact, cite the file and line, and describe when each problem appears and how to verify a fix. Report in this chat and ask the owner before posting to GitHub.',
    ),
  },
  {
    id: 'bug-investigation',
    group: 'coding',
    name: t('Bug 调查', 'Bug investigation'),
    description: t('整理 Bug 的复现步骤，定位原因并提出修复方案。', 'Reproduce a reported bug and trace its cause.'),
    instructions: t(
      '从 Bug 报告中提取环境、预期行为和实际现象。在选定工作树用最小示例复现普通功能故障，记录步骤与观察到的结果。定位第一处偏离预期的代码，给出修复建议和回归测试，得到同意后再动手修改。',
      'Use the report to establish the environment, expected behavior and observed symptom. Reproduce the functional bug in the selected worktree with a minimal example. Locate the first divergence, propose a fix and a regression test, then get approval before editing.',
    ),
  },
  {
    id: 'dependency-updates',
    group: 'coding',
    name: t('依赖更新', 'Dependency updates'),
    description: t('按紧急程度整理依赖更新与建议的验证步骤。', 'Prioritize dependency updates and plan verification.'),
    instructions: t(
      '核对项目清单、锁文件和已提供的版本公告，列出当前版本、建议版本、更新原因及兼容性影响。按可独立测试的依赖组给出升级顺序和验证命令，得到确认后再改动相应依赖。',
      'Compare manifests and lockfiles with the supplied release notes and advisories. List current and proposed versions, urgency and compatibility concerns. Group related packages into independently testable upgrades, describe verification, and wait for approval before making changes.',
    ),
  },
  {
    id: 'unreviewed-work',
    group: 'coding',
    name: t('未评审的智能体工作', 'Unreviewed agent work'),
    description: t('找出智能体已完成、仍待评审的改动。', 'Find completed agent work that still needs a review.'),
    instructions: t(
      '对照项目里提供的任务记录、工作树、差异和 PR 状态，列出已经交付但缺少评审记录的改动。每项附任务、分支、差异或链接，标出最近修改时间和下一位需要行动的人；看不到评审记录时注明待核实。',
      'Compare available task records, worktrees, diffs and PR states. List completed changes awaiting review, with their task, branch, relevant diff or link, last update and next reviewer. Mark review status as unknown when evidence is missing.',
    ),
  },
  {
    id: 'workspace-cleanup',
    group: 'coding',
    name: t('工作区清理', 'Workspace cleanup'),
    description: t('核对已完成或闲置的工作树，列出清理候选。', 'Identify finished or abandoned worktrees for cleanup.'),
    instructions: t(
      '结合任务状态、Git 分支、未提交和未跟踪文件、活动终端及已知合并状态，列出可清理的工作树和需要保留的原因。先给出清单供负责人逐项确认，只处理选中的干净工作树并保留分支。',
      'Use task state, branches, uncommitted and untracked files, active terminals and known merge status to identify cleanup candidates. Explain what each checkout contains, obtain the owner’s selections, and remove only approved clean worktrees while keeping the branches.',
    ),
  },
  {
    id: 'security-check',
    group: 'coding',
    name: t('安全检查', 'Security check'),
    description: t('检查代码改动中的敏感信息、鉴权遗漏与危险默认值。', 'Review changes for exposed secrets and unsafe defaults.'),
    instructions: t(
      '对给定 diff 做防御性审查，重点检查可能泄露的凭据、输入校验、权限判断和不安全的默认配置。每条发现引用文件和行号，说明影响和修复方式；引用日志时遮盖敏感值。',
      'Perform a defensive review of the supplied changes. Check secrets handling, input validation, authorization and default settings. For each finding cite a file and line, describe the impact, suggest a fix and redact sensitive values from any evidence.',
    ),
  },
  {
    id: 'release',
    group: 'releases',
    name: t('发布就绪', 'Release readiness'),
    description: t('汇总阻碍下一次发布的检查、评审和待决事项。', 'Identify outstanding checks, reviews and release blockers.'),
    instructions: t(
      '先确认发布版本或基线，核对已提供的测试与 CI 结果、待评审改动、阻断工单及回滚准备。列出每个阻断项的证据、负责人和解除条件，明确哪些状态仍待核实，最后给出是否就绪的判断。',
      'Confirm the release version or baseline. Review available CI and test results, outstanding reviews, blocking issues and rollback readiness. For each blocker list its evidence, owner and resolution criteria. Flag unknowns and give a release-readiness decision.',
    ),
  },
  {
    id: 'release-notes',
    group: 'releases',
    name: t('发行说明', 'Release notes'),
    description: t('从已合并改动起草用户可读的发行说明。', 'Draft user-facing release notes from merged changes.'),
    instructions: t(
      '确认上次发布的版本或提交，整理此后合并的改动。按新增、修复、变更分组，用用户能观察到的行为描述每条变化，附来源 PR 或提交。省略纯内部重构，并标出需要用户迁移或配置的事项。',
      'Determine the previous release and collect changes merged since then. Organize user-visible effects under Added, Fixed and Changed, link each item to a PR or commit and flag migration steps. Omit internal-only refactors.',
    ),
  },
  {
    id: 'ci-failures',
    group: 'releases',
    name: t('CI 失败', 'CI failures'),
    description: t('解释失败的 CI 检查，区分不稳定测试和真实回归。', 'Explain CI failures and distinguish flaky checks from regressions.'),
    instructions: t(
      '从给定的 CI 日志中找到第一条有因果意义的错误。对比重跑、最近成功的构建和相关变更，分别判断代码回归、不稳定测试或基础设施故障。给出证据、最小验证步骤和后续负责人。',
      'Find the first causal error in the supplied CI logs. Compare reruns, the last successful build and intervening changes to distinguish regressions, flaky tests and infrastructure failures. Report evidence, a minimal verification step and who should follow up.',
    ),
  },
  {
    id: 'deploy-watch',
    group: 'releases',
    name: t('部署监控', 'Deploy watch'),
    description: t('汇总部署的版本与改动，指出失败阶段。', 'Summarize a deployment and flag its failed stages.'),
    instructions: t(
      '根据提供的部署记录核对环境、版本、提交范围和时间。汇总实际发布的改动、结果及健康检查，对失败阶段引用日志并列出待确认影响；需要回滚时先给出依据与选项，由负责人决定。',
      'Use deployment records to identify the environment, revision, change range and time. Summarize shipped changes and health checks. For a failure cite the relevant stage and logs, identify unknown impact, and present any rollback options for the owner to decide.',
    ),
  },
  {
    id: 'support',
    group: 'support',
    name: t('支持分诊', 'Support triage'),
    description: t('从支持讨论中找出未回答的问题和已有工单。', 'Find unanswered support questions and related issues.'),
    instructions: t(
      '阅读提供的支持讨论及已有工单，以具体问题为单位归并重复提问。列出尚未得到答复的问题、原消息链接、相关工单和建议负责人；缺少事实时拟好一条简短的澄清问题。',
      'Review the supplied support conversations and issues. Group duplicate questions, identify those still unanswered and include the original message, related issue and suggested owner. Draft a concise clarifying question where information is missing.',
    ),
  },
  {
    id: 'feedback',
    group: 'support',
    name: t('反馈摘要', 'Feedback digest'),
    description: t('按主题整理反馈，保留数量、原话和关联工单。', 'Group feedback by theme with counts and source quotes.'),
    instructions: t(
      '将提供的反馈按用户想完成的事情和遇到的障碍归类，合并同一反馈的转述。列出各主题的独立反馈数、代表性短引文和相关工单，并标出新出现的问题，避免把个别意见当作趋势。',
      'Group supplied feedback by user goal and obstacle, deduplicating repeated reports. For each theme give the number of independent reports, a short representative quote and related issues. Call out new themes and distinguish isolated requests from trends.',
    ),
  },
  {
    id: 'bug-intake',
    group: 'support',
    name: t('Bug 报告收集', 'Bug report intake'),
    description: t('把零散的故障反馈整理成可复现的工单草稿。', 'Turn incoming bug reports into reproducible issue drafts.'),
    instructions: t(
      '从提供的报告整理标题、环境、版本、复现步骤、预期结果、实际结果和相关附件。检查已有工单是否重复，区分已观察事实与猜测，缺失信息集中成一条追问。先交付草稿供确认。',
      'Draft an issue from the report with a title, environment, version, reproduction steps, expected and actual behavior, and relevant attachments. Check supplied issues for duplicates, distinguish observations from guesses and group missing details into one follow-up. Return the draft for review.',
    ),
  },
  {
    id: 'issue-triage',
    group: 'support',
    name: t('GitHub 议题分诊', 'GitHub issue triage'),
    description: t('建议议题标签，识别重复报告并补齐关键信息。', 'Suggest issue labels, identify duplicates and request missing details.'),
    instructions: t(
      '对提供的 GitHub 议题逐条判断类型、影响及信息完整度。建议标签并链接可能的重复议题，说明匹配依据。每个需要补充的议题拟一条追问，汇总给负责人后再改标签或评论。',
      'Triage the supplied GitHub issues by type, impact and completeness. Suggest labels and potential duplicates with links and reasons. Draft one follow-up per incomplete issue and have the owner review proposed labels or comments before publishing.',
    ),
  },
  {
    id: 'briefing',
    group: 'planning',
    name: t('项目简报', 'Project briefing'),
    description: t('把项目进展、阻塞和需要决策的事项压缩成简报。', 'Summarize project changes, blockers and decisions needed.'),
    instructions: t(
      '先确认项目范围和上次简报的时间。依据任务、提交和工单记录，在十行内说明完成了什么、什么被阻塞、谁需要决定什么。每项附可追溯的来源，依赖或状态不明确时写明待确认。',
      'Confirm the project and reporting period. From available tasks, commits and issues, write a brief of at most ten lines covering what changed, what is blocked and who needs to make which decision. Link evidence and mark uncertain status explicitly.',
    ),
  },
  {
    id: 'docs-upkeep',
    group: 'planning',
    name: t('文档维护', 'Docs upkeep'),
    description: t('找出与已合并代码不一致的文档段落。', 'Locate documentation that no longer matches merged code.'),
    instructions: t(
      '从给定的合并改动追踪受影响的命令、配置、接口与示例。逐条列出文档路径和行号、当前文字、对应实现及建议替换内容，优先处理会导致读者操作失败的差异。',
      'Trace the commands, configuration, APIs and examples affected by the supplied merged changes. For each mismatch provide the documentation path and line, current wording, implementation reference and suggested replacement. Prioritize instructions that would fail for a reader.',
    ),
  },
  {
    id: 'spec-drafts',
    group: 'planning',
    name: t('规格起草', 'Spec drafting'),
    description: t('把讨论整理成可供决策的一页规格草案。', 'Turn a discussion into a one-page specification.'),
    instructions: t(
      '从给定讨论中提炼要解决的问题、用户场景、已确定的决定和范围。写成一页规格草案，列明验收条件、排除项和待决问题；遇到矛盾时附上对应来源并请决策人选择。',
      'Turn the supplied discussion into a one-page spec with the problem, user scenario, agreed decisions, scope, exclusions and acceptance criteria. List unresolved questions and cite conflicting sources so the decision maker can resolve them.',
    ),
  },
  {
    id: 'backlog-cleanup',
    group: 'planning',
    name: t('待办清理', 'Backlog cleanup'),
    description: t('找出积压工单中的重复项、长期停滞项和无主项。', 'Find duplicates, stale work and unowned backlog items.'),
    instructions: t(
      '先确认团队和停滞标准，再检查提供的工单。按重复、长期无进展、无负责人分类，附编号、最近活动、依据和建议处理方式。把关闭、归并或重新分配的候选列给负责人确认。',
      'Confirm the team and staleness criteria, then review supplied issues. Group duplicates, inactive work and unowned items with issue ID, last activity, rationale and a suggested next step. Present closure, merge or reassignment candidates for confirmation.',
    ),
  },
  {
    id: 'incident-notes',
    group: 'ops',
    name: t('事故记录', 'Incident notes'),
    description: t('整理事故时间线和不归责个人的复盘草稿。', 'Build an incident timeline and draft a blameless review.'),
    instructions: t(
      '从提供的告警、日志和讨论提取带时区的时间点，标出发现、影响、缓解与恢复，并为每个事件保留来源。用事实和待验证假设分别描述原因，最后列出待办、负责人和验证条件。',
      'Build a timezone-aware timeline from the supplied alerts, logs and discussion. Cite the source for detection, impact, mitigation and recovery. Separate confirmed causes from hypotheses and draft a blameless review with action owners and verification criteria.',
    ),
  },
  {
    id: 'oncall-handoff',
    group: 'ops',
    name: t('值班交接', 'On-call handoff'),
    description: t('汇总值班期间的告警、事故和未完成跟进。', 'Prepare an on-call handoff with alerts, incidents and open follow-ups.'),
    instructions: t(
      '确定交接时段，根据提供的记录列出仍在发生的事故、已缓解但要观察的告警和未完成的跟进。每项写明当前影响、已采取措施、下一步、负责人及日志或工单链接，先列最紧急事项。',
      'Confirm the handoff period. From available records summarize active incidents, mitigated alerts that need monitoring, and open follow-ups, most urgent first. Include impact, actions taken, next step, owner and a log or issue link for each item.',
    ),
  },
  {
    id: 'followup',
    group: 'personal',
    name: t('待你回复', 'Replies you owe'),
    description: t('从讨论记录中找出待回复的问题和未兑现的承诺。', 'Find questions awaiting your reply and outstanding commitments.'),
    instructions: t(
      '从用户提供的讨论中提取直接向用户提出但尚未回答的问题，以及用户承诺完成的事项。带上对方、原消息、约定时间和下一步，检查后续消息是否已解决。需要回复时只准备草稿。',
      'Review the supplied threads for direct questions awaiting the owner’s reply and commitments the owner made. Check subsequent messages for resolution. Include the requester, source, due date where known and next step. Prepare a draft when a reply is needed.',
    ),
  },
  {
    id: 'standup',
    group: 'personal',
    name: t('每日站会笔记', 'Daily standup notes'),
    description: t('整理昨天交付、今天计划和阻塞事项。', 'Summarize yesterday’s work, today’s plan and blockers.'),
    instructions: t(
      '用任务、提交、PR 和智能体交付记录归纳昨天已经完成的工作，列出今天的优先事项和需要协助的阻塞。为关键进展附链接，区分已交付和仍在进行的工作，输出可直接在站会上使用的短稿。',
      'Use supplied tasks, commits, PRs and agent handoffs to summarize yesterday’s deliveries, today’s priorities and blockers needing help. Link key changes, distinguish completed work from work in progress and produce a short standup-ready note.',
    ),
  },
  {
    id: 'email-digest',
    group: 'personal',
    name: t('邮件摘要', 'Email digest'),
    description: t('按时间整理所提供邮件中需要回复的事项。', 'Identify supplied emails that need a reply.'),
    instructions: t(
      '从用户提供的邮件或已授权可读的摘要中，找出明确需要用户回答或采取行动的邮件，按最新在前排列。逐封列出发件人、主题、请求、期限及建议回复要点。只在当前会话整理，保留原文中的时间和语义。',
      'From emails or summaries available to you, identify messages requiring the owner’s reply or action and order them newest first. Include sender, subject, request, deadline and suggested reply points. Keep the digest and drafts in this chat.',
    ),
  },
  {
    id: 'meeting-prep',
    group: 'personal',
    name: t('会议准备', 'Meeting prep'),
    description: t('把议程与相关议题、PR 和文档整理成会前材料。', 'Prepare a meeting brief with relevant issues, PRs and documents.'),
    instructions: t(
      '先确认会议时间、参会人和目标。根据已提供的议程、工单、PR 和文档，列出背景、上次决定、待讨论的问题与本次需要的决定。关键材料附链接，缺少的背景写成会前可询问的问题。',
      'Confirm the meeting time, participants and objective. Use the supplied agenda, issues, PRs and documents to summarize context, previous decisions, discussion points and decisions needed now. Link key material and turn gaps into questions for the meeting.',
    ),
  },
] satisfies ReadonlyArray<{
  id: string;
  group: (typeof orcaBotPresetGroups)[number]['id'];
  name: string;
  description: string;
  instructions: string;
}>;
