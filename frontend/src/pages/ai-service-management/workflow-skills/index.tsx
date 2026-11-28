import {
  CopyOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { useAccess, useModel } from '@umijs/max';
import {
  Alert,
  App,
  Button,
  Drawer,
  Form,
  Input,
  Popconfirm,
  Select,
  Space,
  Table,
  Tag,
  Tooltip,
  Typography,
} from 'antd';
import type { ColumnsType } from 'antd/es/table';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { AdminEmpty, AdminHeading, useAdminStyles } from '../admin-ui';
import type { WorkflowSkill } from '../workflow-service';
import {
  copyWorkflowSkill,
  createWorkflowSkill,
  deleteWorkflowSkill,
  queryTenantWorkflowSkill,
  queryTenantWorkflowSkills,
  queryTenantWorkflowSkillTemplate,
  queryWorkflowAgents,
  queryWorkflowSkill,
  queryWorkflowSkills,
  restoreTenantWorkflowSkill,
  updateTenantWorkflowSkill,
  updateWorkflowSkill,
} from '../workflow-service';

type EditorMode = 'create' | 'edit' | 'copy' | 'view';
type SkillForm = { code: string; content: string };

const builtinAgentNames = new Map([
  ['short-drama-global-understanding', '剧情全局理解'],
  ['short-drama-episode-splitting', '剧集智能拆分'],
  ['short-drama-episode-summary', '剧集概要提炼'],
  ['short-drama-asset-recognition', '角色场景道具识别'],
  ['short-drama-storyboard', '分镜规划'],
  ['script-review', '剧本审核'],
]);

import TenantSkillTemplatePicker from './TenantSkillTemplatePicker';
import SkillFormatPanel, { checkSkill } from './SkillFormatPanel';
import SkillOrganizePreview from './SkillOrganizePreview';
import SkillFileImport from './SkillFileImport';

const starter = `---
name: my-skill
description: 描述这个 Skill 提供的方法论
---

# 使用说明

在这里编写可被 Agent 按序加载的完整 Markdown 指令。
`;

const errorMessage = (error: unknown, fallback: string) => {
  if (typeof error === 'object' && error && 'data' in error) {
    const data = (
      error as { data?: { errorCode?: string; errorMessage?: string } }
    ).data;
    if (data?.errorMessage) return data.errorMessage;
  }
  return error instanceof Error && error.message ? error.message : fallback;
};

const WorkflowSkillsPage = ({ tenantId }: { tenantId?: number }) => {
  const { styles } = useAdminStyles();
  const access = useAccess();
  const tenantMode = tenantId !== undefined;
  const [authorizedTenant, setAuthorizedTenant] = useState<number>();
  const editable = Boolean(
    tenantMode
      ? authorizedTenant === tenantId
      : access.canEditWorkflowSkills,
  );
  const canViewAgents = !tenantMode && Boolean(access.canViewWorkflowAgents);
  const { message } = App.useApp();
  const [form] = Form.useForm<SkillForm>();
  const formatDraft = Form.useWatch('content',form);
  const [skills, setSkills] = useState<WorkflowSkill[]>([]);
  const [agentNames, setAgentNames] = useState(builtinAgentNames);
  const [query, setQuery] = useState('');
  const [search, setSearch] = useState('');
  const [agentFilter, setAgentFilter] = useState<string>();
  const [scopeFilter, setScopeFilter] = useState<'SYSTEM' | 'TENANT'>();
  const [tenantFilter, setTenantFilter] = useState<number>();
  const [tenantNames, setTenantNames] = useState(new Map<number, string>());
  const requestId = useRef(0);
  const templateRequestId = useRef(0);
  const [templateLoading, setTemplateLoading] = useState(false);
  const [loading, setLoading] = useState(false);
  const [saving, setSaving] = useState(false);
  const [mode, setMode] = useState<EditorMode>();
  const organizedRevision = useRef<string | undefined>(undefined);
  const [source, setSource] = useState<WorkflowSkill>();
  const editorIdentity = `${tenantId}:${mode}:${source?.code}:${source?.revision}`;
  const activeEditor = useRef(editorIdentity);
  activeEditor.current = editorIdentity;
  const [editorError, setEditorError] = useState<string>();
  const [conflict, setConflict] = useState(false);

  const load = useCallback(
    async (search?: string) => {
      const currentRequest = ++requestId.current;
      setLoading(true);
      try {
        const filters = {
          agentCode: agentFilter,
          scope: scopeFilter,
          tenantId: tenantFilter,
        };
        const response =
          tenantId !== undefined
            ? await queryTenantWorkflowSkills(
                tenantId,
                search || undefined,
                filters,
              )
            : await queryWorkflowSkills(search || undefined, filters);
        if (currentRequest !== requestId.current) return;
        // The team list enforces the same grant as writes; use its live decision for these buttons.
        setAuthorizedTenant(tenantId);
        setSkills(response.data ?? []);
        setTenantNames(
          (previous) =>
            new Map([
              ...previous,
              ...(response.data ?? [])
                .filter((skill) => skill.tenantId != null)
                .map((skill): [number, string] => [
                  skill.tenantId as number,
                  skill.tenantName || String(skill.tenantId),
                ]),
            ]),
        );
      } catch (caught) {
        if (currentRequest === requestId.current) {
          setAuthorizedTenant(undefined);
          if (tenantMode) { setSkills([]); setSource(undefined); setMode(undefined); }
          message.error(errorMessage(caught, '加载 Skill 失败'));
        }
      } finally {
        if (currentRequest === requestId.current) setLoading(false);
      }
    },
    [message, tenantId, tenantMode, agentFilter, scopeFilter, tenantFilter],
  );

  useEffect(() => {
    void load(search);
    return () => {
      requestId.current += 1;
    };
  }, [load, search]);

  useEffect(
    () => () => {
      templateRequestId.current += 1;
    },
    [],
  );

  useEffect(() => {
    if (!canViewAgents) {
      setAgentNames(builtinAgentNames);
      return;
    }
    let active = true;
    void queryWorkflowAgents()
      .then((response) => {
        if (active) {
          setAgentNames(
            new Map([
              ...builtinAgentNames,
              ...(response.data ?? []).map((agent): [string, string] => [
                agent.code,
                agent.name,
              ]),
            ]),
          );
        }
      })
      .catch(() => {
        if (active) setAgentNames(builtinAgentNames);
      });
    return () => {
      active = false;
    };
  }, [canViewAgents]);

  const referenceLabel = useCallback(
    (code: string) => {
      const name = agentNames.get(code);
      return name && name !== code ? `${name}（${code}）` : code;
    },
    [agentNames],
  );

  const openEditor = (editorMode: EditorMode, record?: WorkflowSkill) => {
    organizedRevision.current = undefined;
    setMode(editorMode);
    setSource(record);
    setEditorError(undefined);
    setConflict(false);
    form.setFieldsValue(
      record
        ? {
            code: editorMode === 'copy' ? `${record.code}-copy` : record.code,
            content: record.content,
          }
        : { code: '', content: starter },
    );
  };

  const editTenantSkill = async (record: WorkflowSkill) => {
    if (tenantId === undefined) return;
    try {
      const response = await queryTenantWorkflowSkill(tenantId, record.code);
      openEditor('edit', response.data);
    } catch (caught) {
      message.error(errorMessage(caught, '加载团队 Skill 失败'));
    }
  };

  const createTenantSkill = async (tenantSkillCode: string) => {
    if (tenantId === undefined || templateLoading) return;
    const currentRequest = ++templateRequestId.current;
    setTemplateLoading(true);
    try {
      const response = await queryTenantWorkflowSkillTemplate(
        tenantId,
        tenantSkillCode,
      );
      if (currentRequest !== templateRequestId.current) return;
      if (!response.data) throw new Error('系统 Skill 模板为空，请重试');
      openEditor('create', {
        ...response.data,
        revision: 'NEW',
        scope: 'TENANT',
        tenantId,
        priority: 200,
        tenantEditable: true,
      });
    } catch (caught) {
      if (currentRequest === templateRequestId.current)
        message.error(errorMessage(caught, '加载系统 Skill 模板失败，请重试'));
    } finally {
      if (currentRequest === templateRequestId.current)
        setTemplateLoading(false);
    }
  };

  const canEditRow = (record: WorkflowSkill) =>
    editable &&
    (tenantMode ? record.tenantEditable : record.scope !== 'TENANT');

  const validateContent = (_: unknown, value?: string) => {
    if (!value?.trim()) return Promise.reject(new Error('请输入完整 SKILL.md'));
    if (tenantMode) return Promise.resolve(); // Team drafts may use the system header for plain TXT.
    const match = value.match(/^---\s*\n([\s\S]*?)\n---(?:\s*\n|$)/);
    if (
      !match ||
      !/^name:\s*\S+/m.test(match[1]) ||
      !/^description:\s*\S+/m.test(match[1])
    ) {
      return Promise.reject(
        new Error('frontmatter 必须包含 name 和 description'),
      );
    }
    return Promise.resolve();
  };

  const save = async () => {
    const values = await form.validateFields();
    setSaving(true);
    setEditorError(undefined);
    setConflict(false);
    try {
      if (tenantId !== undefined && source) {
        const checked = await checkSkill(tenantId, source.code, source.revision, values.content, organizedRevision.current);
        if (activeEditor.current !== editorIdentity || values.content !== form.getFieldValue('content')) return;
        if (!checked.valid) throw new Error(checked.issues.map(issue => issue.message).join('；'));
        await updateTenantWorkflowSkill(
          tenantId,
          source.code,
          values.content,
          source.revision,
          checked.templateRevision,
        );
      } else if (mode === 'edit' && source) {
        await updateWorkflowSkill(source.code, values.content, source.revision);
      } else if (mode === 'copy' && source) {
        await copyWorkflowSkill(source.code, values.code);
      } else {
        await createWorkflowSkill(values.code, values.content);
      }
      message.success(
        tenantMode
          ? '团队 Skill 已保存，可在项目中选择'
          : 'Skill 已保存并立即生效',
      );
      setMode(undefined);
      await load(search);
    } catch (caught) {
      const text = errorMessage(caught, 'Skill 保存失败');
      setEditorError(text);
      setConflict(/冲突|修改|revision|CONFLICT/i.test(text));
    } finally {
      setSaving(false);
    }
  };

  const reloadLatest = async () => {
    if (!source) return;
    const response =
      tenantId === undefined
        ? await queryWorkflowSkill(source.code)
        : await queryTenantWorkflowSkill(tenantId, source.code);
    setSource(response.data);
    form.setFieldsValue({
      code: response.data.code,
      content: response.data.content,
    });
    setConflict(false);
    setEditorError(undefined);
  };

  const columns = useMemo<ColumnsType<WorkflowSkill>>(
    () => [
      {
        title: 'Skill',
        dataIndex: 'name',
        width: 190,
        render: (_, record) => (
          <Space orientation="vertical" size={0}>
            <Typography.Text strong>{record.name}</Typography.Text>
            <Typography.Text
              type="secondary"
              style={{ maxWidth: 165 }}
              ellipsis={{
                tooltip: `${record.code} · 内容 revision：${record.revision}`,
              }}
            >
              {record.code}
            </Typography.Text>
          </Space>
        ),
      },
      { title: '描述', dataIndex: 'description', ellipsis: true, width: 175 },
      {
        title: '系统内置',
        dataIndex: 'scope',
        width: 90,
        render: (scope) => (
          <Tag color={scope === 'TENANT' ? 'blue' : 'default'}>
            {scope === 'TENANT' ? '租户级' : '系统内置'}
          </Tag>
        ),
      },
      {
        title: '所属租户',
        dataIndex: 'tenantName',
        width: 110,
        ellipsis: true,
        render: (_, record) =>
          record.scope === 'TENANT'
            ? `${record.tenantName || record.tenantId}（${record.tenantId}）`
            : '系统共享',
      },
      {
        title: '优先级',
        width: 65,
        render: (_, record) =>
          record.priority ?? (record.scope === 'TENANT' ? 200 : 100),
      },
      {
        title: '引用 Agent',
        dataIndex: 'referencingAgentCodes',
        width: 140,
        render: (codes: string[]) => (
          <Tooltip title={codes.map(referenceLabel).join('、')}>
            <div className={styles.tagGroup}>
              {codes.slice(0, 2).map((code) => (
                <Tag key={code} title={code}>
                  {agentNames.get(code) || code}
                </Tag>
              ))}
              {codes.length > 2 && <small>另 {codes.length - 2} 项</small>}
            </div>
          </Tooltip>
        ),
      },
      {
        title: '操作',
        width: 190,
        fixed: 'right',
        render: (_, record) => (
          <Space size={0} wrap>
            {!canEditRow(record) && (
              <Button type="link" onClick={() => openEditor('view', record)}>
                查看
              </Button>
            )}
            {canEditRow(record) && (
              <Button
                type="link"
                icon={<EditOutlined />}
                onClick={() =>
                  tenantMode
                    ? void editTenantSkill(record)
                    : openEditor('edit', record)
                }
              >
                {tenantMode && record.scope !== 'TENANT' ? '自定义' : '编辑'}
              </Button>
            )}
            {editable && !tenantMode && record.scope !== 'TENANT' && (
              <Button
                type="link"
                icon={<CopyOutlined />}
                onClick={() => openEditor('copy', record)}
              >
                复制
              </Button>
            )}
            {tenantMode && canEditRow(record) && record.scope === 'TENANT' && (
              <Popconfirm
                title="删除此团队 Skill？此操作无法撤销。"
                okText="确认删除"
                cancelText="取消"
                onConfirm={async () => {
                  if (tenantId === undefined) return;
                  try {
                    await restoreTenantWorkflowSkill(
                      tenantId,
                      record.code,
                      record.revision,
                    );
                    message.success('团队 Skill 已删除');
                    await load(search);
                  } catch (caught) {
                    message.error(errorMessage(caught, '删除失败'));
                  }
                }}
              >
                <Button type="link" danger>删除</Button>
              </Popconfirm>
            )}
            {editable && !tenantMode && record.scope !== 'TENANT' && (
              <Popconfirm
                title={
                  record.referencingAgentCodes.length
                    ? `正在被 ${record.referencingAgentCodes.map(referenceLabel).join('、')} 引用，不能删除`
                    : '确认删除这个 Skill？'
                }
                disabled={record.referencingAgentCodes.length > 0}
                onConfirm={async () => {
                  await deleteWorkflowSkill(record.code);
                  await load(search);
                }}
              >
                <Button
                  type="link"
                  danger
                  disabled={record.referencingAgentCodes.length > 0}
                  icon={<DeleteOutlined />}
                >
                  删除
                </Button>
              </Popconfirm>
            )}
          </Space>
        ),
      },
    ],
    [agentNames, editable, load, referenceLabel, tenantMode, tenantId, search],
  );

  return (
    <>
      <div className={styles.page}>
        <AdminHeading
          title={tenantMode ? '团队 Skill' : 'Skill 管理'}
          description={
            tenantMode
              ? '维护本团队的资产提取和分镜方案。项目在更多设置中选用后生效。'
              : '管理完整 SKILL.md 创作规则，保存后由引用的 Agent 立即读取；团队版本由所属团队的授权成员维护。'
          }
        />
        <div className={styles.surface}>
          <div className={styles.filters}>
            <Space wrap>
              <Input.Search
                allowClear
                placeholder="搜索 Skill 名称或 code"
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                onSearch={setSearch}
                style={{ width: 320 }}
              />
              <Select
                aria-label="按 Agent 筛选"
                placeholder="全部 Agent"
                allowClear
                showSearch={{ optionFilterProp: 'label' }}
                value={agentFilter}
                onChange={setAgentFilter}
                style={{ width: 240 }}
                options={[...agentNames]
                  .filter(
                    ([code]) =>
                      !tenantMode || ['short-drama-storyboard', 'short-drama-asset-recognition'].includes(code),
                  )
                  .map(([value, name]) => ({
                    value,
                    label: `${name}（${value}）`,
                  }))}
              />
              {!tenantMode && (
                <Select
                  aria-label="按系统内置筛选"
                  placeholder="全部级别"
                  allowClear
                  value={scopeFilter}
                  onChange={setScopeFilter}
                  style={{ width: 150 }}
                  options={[
                    { value: 'SYSTEM', label: '系统内置' },
                    { value: 'TENANT', label: '租户级' },
                  ]}
                />
              )}
              {!tenantMode && (
                <Select
                  aria-label="按所属租户筛选"
                  placeholder="全部租户"
                  allowClear
                  showSearch={{ optionFilterProp: 'label' }}
                  value={tenantFilter}
                  onChange={setTenantFilter}
                  style={{ width: 200 }}
                  options={[...tenantNames].map(([value, name]) => ({
                    value,
                    label: `${name}（${value}）`,
                  }))}
                />
              )}
              {editable && !tenantMode && (
                <Button
                  type="primary"
                  icon={<PlusOutlined />}
                  onClick={() => openEditor('create')}
                >
                  新增系统 Skill
                </Button>
              )}
              {editable && tenantMode && (
                <Button type="primary" aria-label="新增团队 Skill" loading={templateLoading} onClick={() => createTenantSkill('short-drama-storyboard-production')}>
                  新增团队 Skill
                </Button>
              )}
            </Space>
          </div>
          <Table
            className={styles.compactTable}
            size="small"
            scroll={{ x: 960 }}
            locale={{
              emptyText: (
                <AdminEmpty
                  title="暂无 Skill"
                  description="可调整筛选条件，或创建新的 Skill 规则。"
                />
              ),
            }}
            rowKey={(record) =>
              `${record.scope || 'SYSTEM'}:${record.tenantId || 'system'}:${record.code}`
            }
            loading={loading}
            columns={columns}
            dataSource={skills}
            pagination={{ pageSize: 20 }}
          />
        </div>
      </div>

      <Drawer
        rootClassName={styles.overlay}
        title={
          mode === 'create'
            ? tenantMode
              ? '新增团队 Skill'
              : '新增系统 Skill'
            : mode === 'copy'
              ? '复制 Skill'
              : `${mode === 'view' ? '查看' : '编辑'} Skill：${source?.name ?? ''}`
        }
        open={Boolean(mode)}
        size="large"
        onClose={() => { templateRequestId.current += 1; setTemplateLoading(false); setMode(undefined); }}
        destroyOnHidden
        extra={
          mode !== 'view' && (
            <Button type="primary" loading={saving} disabled={templateLoading} onClick={save}>
              {tenantMode ? "保存团队方案" : "保存并立即生效"}
            </Button>
          )
        }
      >
        <Alert
          type={mode === 'view' ? 'info' : 'warning'}
          showIcon
          title={
            tenantMode
              ? '在 name 中填写方案名称。保存后，仅选用此方案的项目在新任务中使用本规则。'
              : '保存后立即生效；修改会影响所有引用该 Skill 的 Agent。'
          }
          description={
            source?.referencingAgentCodes.length
              ? `当前引用：${source.referencingAgentCodes.map(referenceLabel).join('、')}`
              : '当前没有 Agent 引用。'
          }
          style={{ marginBottom: 16 }}
        />
        {editorError && (
          <Alert
            type="error"
            title={editorError}
            description={
              conflict
                ? '编辑器中的未保存内容已保留。确认后可显式加载服务器最新文件。'
                : undefined
            }
            action={
              conflict ? (
                <Button icon={<ReloadOutlined />} onClick={reloadLatest}>
                  加载最新文件
                </Button>
              ) : undefined
            }
            style={{ marginBottom: 16 }}
          />
        )}
        <Form form={form} layout="vertical">
          <Form.Item
            name="code"
            label="Skill code"
            rules={[
              { required: true },
              {
                pattern: /^[a-z0-9]+(?:-[a-z0-9]+)*$/,
                message: '请输入小写 kebab-case',
              },
            ]}
          >
            <Input
              disabled={mode === 'edit' || mode === 'view' || tenantMode}
            />
          </Form.Item>
          {tenantId !== undefined && mode === 'create' && source && (
            <Space wrap style={{ marginBottom: 16 }}>
              <TenantSkillTemplatePicker tenantId={tenantId} value={source.code} loading={templateLoading || saving}
                onCreate={(code) => {
                  if (form.getFieldValue('content') !== source.content && !window.confirm('切换模板会替换当前草稿，是否继续？')) return;
                  void createTenantSkill(code);
                }} />
            </Space>
          )}
          {tenantMode && mode === 'create' && (
            <SkillFileImport disabled={saving || templateLoading}
              getDraft={() => source?.content || ''}
              onImport={(content) => form.setFieldValue('content', content)} />
          )}
          <Form.Item
            name="content"
            label="完整 SKILL.md"
            rules={[{ validator: validateContent }]}
            extra={tenantMode && mode === 'create' ? '可以只填写正文，缺少的名称和描述会沿用所选模板。' : '需要 YAML frontmatter（name、description）和 Markdown 正文。'}
          >
            <Input.TextArea
              readOnly={mode === 'view' || templateLoading}
              autoSize={{ minRows: 22, maxRows: 36 }}
              spellCheck={false}
              style={{
                fontFamily: 'ui-monospace, SFMono-Regular, Consolas, monospace',
              }}
            />
          </Form.Item>
          {tenantId !== undefined && source && (mode === 'create' || mode === 'edit') && (
            <SkillFormatPanel key={`${tenantId}:${source.code}:${source.revision}`} tenant={tenantId} code={source.code} revision={source.revision}
              text={formatDraft ?? ''} disabled={saving || templateLoading} change={text=>form.setFieldValue('content',text)} />
          )}
          {tenantId !== undefined && source && (mode === 'create' || mode === 'edit') && (source.templateCode ?? source.code) === 'short-drama-storyboard-production' && (
            <SkillOrganizePreview key={`${tenantId}:${mode}:${source.code}:${source.revision}`} tenant={tenantId} code={source.code} revision={source.revision}
              disabled={saving || templateLoading} draft={() => form.getFieldValue('content') || ''}
              apply={(text, revision) => {
                // An existing project's selected Skill must survive a candidate trial unchanged.
                if (mode === 'edit') {
                  openEditor('create', { ...source, code: source.templateCode ?? source.code, revision: 'NEW' });
                }
                form.setFieldValue('content', text);
                organizedRevision.current = revision;
              }} />
          )}
        </Form>
      </Drawer>
    </>
  );
};

export default WorkflowSkillsPage;

export const TenantWorkflowSkillsPage = () => {
  const { initialState } = useModel('@@initialState');
  const tenantId = initialState?.currentTenantId;
  if (!tenantId) return <Alert type="info" title="请先选择创作团队" />;
  return <WorkflowSkillsPage key={tenantId} tenantId={tenantId} />;
};
