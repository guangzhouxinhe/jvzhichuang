import {
  CopyOutlined,
  DeleteOutlined,
  EditOutlined,
  PlusOutlined,
  ReloadOutlined,
} from '@ant-design/icons';
import { history, request, useAccess, useModel } from '@umijs/max';
import {
  Alert,
  App,
  Button,
  Drawer,
  Form,
  Input,
  Modal,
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
  deleteWorkflowSkill,
  queryTenantWorkflowSkill,
  queryTenantWorkflowSkills,
  queryTenantWorkflowSkillTemplate,
  queryWorkflowAgents,
  queryWorkflowSkill,
  queryWorkflowSkills,
  restoreTenantWorkflowSkill,
} from '../workflow-service';

type EditorMode = 'create' | 'edit' | 'copy' | 'view';
type SkillForm = { code: string; name: string; description: string; content: string; header: string };

const builtinAgentNames = new Map([
  ['short-drama-global-understanding', '剧情全局理解'],
  ['short-drama-episode-splitting', '剧集智能拆分'],
  ['short-drama-episode-summary', '剧集概要提炼'],
  ['short-drama-asset-recognition', '角色场景道具识别'],
  ['short-drama-storyboard', '分镜规划'],
  ['script-review', '剧本审核'],
]);

import TenantSkillTemplatePicker from './TenantSkillTemplatePicker';
import SkillFormatPanel from './SkillFormatPanel';
import SkillOrganizePreview from './SkillOrganizePreview';
import SkillFileImport from './SkillFileImport';
import { joinSkill, skillTime, splitSkill } from './skill-document';

const emptyForm = {code:'',name:'',description:'',content:'',header:''};
type Draft = {id:string;code?:string;templateCode?:string;baseRevision?:string;name:string;description:string;content:string;revision:string;updatedAt:string};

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
  const draftName = Form.useWatch('name', form);
  const draftDescription = Form.useWatch('description', form);
  const fullDraft = () => joinSkill(form.getFieldValue('header') || '', form.getFieldsValue());
  const applyDocument = (text: string) => {form.setFieldsValue(splitSkill(text));setDirty(true);};
  const formattedDraft = joinSkill(form.getFieldValue('header') || '', { name: draftName || '', description: draftDescription || '', content: formatDraft || '' });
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
  const [editorError, setEditorError] = useState<string>();
  const [conflict, setConflict] = useState(false);
  const [dirty,setDirty] = useState(false);
  const [leaveAction,setLeaveAction] = useState<(()=>void)>();
  const [selectedTemplate,setSelectedTemplate] = useState<string>();
  const draftUrl = '/api/workflow-skill-drafts';
  const draftParams = tenantId === undefined ? {} : {tenantId};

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
        const drafts=await request<{data:Draft[]}>(draftUrl,{params:draftParams});
        if (currentRequest !== requestId.current) return;
        const draftRows:WorkflowSkill[]=drafts.data.map(d=>({code:d.code||'',name:d.name||'未命名草稿',description:d.description,content:d.content,revision:d.baseRevision||'NEW',baseRevision:d.baseRevision,
          draftId:d.id,draftRevision:d.revision,templateCode:d.templateCode,updatedAt:d.updatedAt,scope:tenantMode?'TENANT':'SYSTEM',tenantId,tenantEditable:true,priority:tenantMode?200:100,referencingAgentCodes:[]}));
        const term=(search || '').trim().toLowerCase();
        const visibleDrafts=draftRows.filter(row=>(!term || `${row.code} ${row.name} ${row.description}`.toLowerCase().includes(term))
          && (!scopeFilter || row.scope===scopeFilter) && (tenantFilter===undefined || row.tenantId===tenantFilter)
          && (!agentFilter || (row.templateCode?.startsWith('short-drama-storyboard-production') ? agentFilter==='short-drama-storyboard'
            : row.templateCode?.startsWith('short-drama-asset-') && agentFilter==='short-drama-asset-recognition')));
        setSkills([...visibleDrafts,...(response.data ?? [])]);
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
          if (tenantMode) setSkills([]);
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
    setDirty(false);
    setSelectedTemplate(record?.templateCode || (record && !record.draftId ? record.code : undefined));
    organizedRevision.current = undefined;
    setMode(editorMode);
    setSource(record);
    setEditorError(undefined);
    setConflict(false);
    form.setFieldsValue(
      record
        ? {
            code: editorMode === 'copy' ? `${record.code}-copy` : record.code,
            ...splitSkill(record.content),
          }
        : emptyForm,
    );
  };

  const editTenantSkill = async (record: WorkflowSkill, copyFree = false) => {
    if (tenantId === undefined) return;
    try {
      const response = await queryTenantWorkflowSkill(tenantId, record.code);
      if (copyFree) {
        const skill = response.data;
        openEditor('create', { ...skill, code: '', templateCode: skill.templateCode || skill.code, revision: 'NEW', baseRevision: 'NEW' });
        form.setFieldValue('name', `${skill.name}（自由版）`);
        setDirty(true);
      } else openEditor('edit', response.data);
    } catch (caught) {
      message.error(errorMessage(caught, '加载团队 Skill 失败'));
    }
  };

  const createTenantSkill = async (tenantSkillCode: string) => {
    if (templateLoading) return;
    const currentRequest = ++templateRequestId.current;
    setTemplateLoading(true);
    try {
      const response = tenantId === undefined ? await queryWorkflowSkill(tenantSkillCode) : await queryTenantWorkflowSkillTemplate(
        tenantId,
        tenantSkillCode,
      );
      if (currentRequest !== templateRequestId.current) return;
      if (!response.data) throw new Error('系统 Skill 模板为空，请重试');
      const values=splitSkill(response.data.content);
      setSelectedTemplate(tenantSkillCode);
      if(tenantMode) setSource({
        ...response.data,
        code: source?.draftId ? source.code : response.data.code,
        draftId:source?.draftId,draftRevision:source?.draftRevision,
      revision: source?.draftId ? source.revision : 'NEW',
      baseRevision: source?.baseRevision,
        scope: 'TENANT',
        tenantId,
        priority: 200,
        tenantEditable: true,
      });
      form.setFieldsValue({...values,...(tenantMode?{code:tenantSkillCode}:{})});
      setDirty(true);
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
    if (!value?.trim()) return Promise.reject(new Error('请输入 Skill 正文'));
    return Promise.resolve();
  };

  const save = async () => {
    await form.validateFields();
    setSaving(true);
    setEditorError(undefined);
    setConflict(false);
    try {
      const draft=await persistDraft();
      await request(`${draftUrl}/${draft.id}/publish`,{method:'POST',params:draftParams,data:{expectedRevision:draft.revision}});
      message.success(
        tenantMode
          ? '团队 Skill 已保存，可在项目中选择'
          : 'Skill 已保存并立即生效',
      );
      setDirty(false);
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

  const persistDraft = async () => {
    const values=form.getFieldsValue();
    const {data}=await request<{data:Draft}>(draftUrl,{method:'POST',params:draftParams,data:{
      id:source?.draftId,expectedRevision:source?.draftRevision,
      code:tenantMode && mode==='create' && !source?.draftId ? undefined : values.code,
      templateCode:selectedTemplate || source?.templateCode,
      baseRevision:source?.baseRevision || (mode==='edit' && !source?.draftId ? source?.revision : 'NEW'),
      name:values.name||'',description:values.description||'',content:fullDraft(),
    }});
    setSource({...source,code:data.code||'',name:data.name,description:data.description,content:data.content,
      revision:data.baseRevision||'NEW',baseRevision:data.baseRevision,draftId:data.id,draftRevision:data.revision,
      templateCode:data.templateCode,scope:tenantMode?'TENANT':'SYSTEM',tenantId,tenantEditable:true,priority:tenantMode?200:100,referencingAgentCodes:source?.referencingAgentCodes||[]});
    setDirty(false);
    return data;
  };
  const saveDraft = async (after?:()=>void) => {
    setSaving(true);
    try {await persistDraft();message.success('草稿已保存，未启用');after?.();await load(search);}
    catch(error){setEditorError(errorMessage(error,'草稿保存失败'));}
    finally{setSaving(false);}
  };
  const closeEditor = () => {templateRequestId.current++;setTemplateLoading(false);setMode(undefined);setDirty(false);};
  const requestLeave = (action:()=>void) => {
    if(saving) return;
    if(dirty && mode && mode!=='view') setLeaveAction(()=>action); else action();
  };
  useEffect(()=>{
    if((!dirty && !saving) || !mode || mode==='view') return;
    const before=(event:BeforeUnloadEvent)=>{event.preventDefault();event.returnValue='';};
    window.addEventListener('beforeunload',before);
    const unblock=history.block(transition=>{if(!saving)setLeaveAction(()=>()=>{unblock();transition.retry();});});
    const tab=(event:Event)=>{event.preventDefault();if(!saving)setLeaveAction(()=>()=>{closeEditor();(event as CustomEvent<()=>void>).detail();});};
    window.addEventListener('workflow-skill-leave',tab);
    return ()=>{unblock();window.removeEventListener('beforeunload',before);window.removeEventListener('workflow-skill-leave',tab);};
  },[dirty,mode,saving]);

  const reloadLatest = async () => {
    if (!source) return;
    if(source.draftId){const {data}=await request<{data:Draft[]}>(draftUrl,{params:draftParams});const latest=data.find(d=>d.id===source.draftId);if(!latest)return;openEditor('edit',{...source,content:latest.content,name:latest.name,description:latest.description,code:latest.code||'',revision:latest.baseRevision||'NEW',baseRevision:latest.baseRevision,draftRevision:latest.revision,templateCode:latest.templateCode});return;}
    const response =
      tenantId === undefined
        ? await queryWorkflowSkill(source.code)
        : await queryTenantWorkflowSkill(tenantId, source.code);
    setSource(response.data);
    form.setFieldsValue({
      code: response.data.code,
      ...splitSkill(response.data.content),
    });
    setConflict(false);
    setEditorError(undefined);
    setDirty(false);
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
      {title:'状态',width:100,render:(_,record)=><Tag color={record.draftId?'default':'green'}>{record.draftId?'草稿':'可用'}</Tag>},
      { title: '最后修改时间（北京时间）', dataIndex: 'updatedAt', width: 190,
        render: (value) => skillTime(value), sorter: (a, b) => (a.updatedAt || '').localeCompare(b.updatedAt || '') },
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
                  record.draftId ? openEditor('edit',record) : tenantMode
                    ? void editTenantSkill(record)
                    : openEditor('edit', record)
                }
              >
                {tenantMode && record.scope !== 'TENANT' ? '自定义' : '编辑'}
              </Button>
            )}
            {tenantMode && !record.draftId && record.scope === 'TENANT' && canEditRow(record)
              && !record.code.startsWith('variant-free-')
              && (record.templateCode || record.code).startsWith('short-drama-storyboard-production') && (
              <Button type="link" icon={<CopyOutlined />} onClick={() => void editTenantSkill(record, true)}>
                另存自由版
              </Button>
            )}
            {!record.draftId && editable && !tenantMode && record.scope !== 'TENANT' && (
              <Button
                type="link"
                icon={<CopyOutlined />}
                onClick={() => openEditor('copy', record)}
              >
                复制
              </Button>
            )}
            {record.draftId && canEditRow(record) && <Popconfirm title="删除此草稿？" onConfirm={async()=>{await request(`${draftUrl}/${record.draftId}`,{method:'DELETE',params:draftParams,data:{expectedRevision:record.draftRevision}});await load(search);}}><Button type="link" danger>删除草稿</Button></Popconfirm>}
            {!record.draftId && tenantMode && canEditRow(record) && record.scope === 'TENANT' && (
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
            {!record.draftId && editable && !tenantMode && record.scope !== 'TENANT' && (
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
                <Button type="primary" aria-label="新增团队 Skill" loading={templateLoading} onClick={() => openEditor('create')}>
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
              `${record.scope || 'SYSTEM'}:${record.tenantId || 'system'}:${record.draftId || record.code}`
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
        onClose={() => requestLeave(closeEditor)}
        destroyOnHidden
        extra={
          mode !== 'view' && (
            <Space><Button loading={saving} disabled={templateLoading} onClick={()=>void saveDraft()}>保存草稿</Button><Button type="primary" loading={saving} disabled={templateLoading || (tenantMode && !selectedTemplate && !source?.templateCode)} onClick={save}>保存并启用</Button></Space>
          )
        }
      >
        <Alert
          type={mode === 'view' ? 'info' : 'warning'}
          showIcon
          title={
            tenantMode
              ? '草稿不影响现有项目；启用后供项目新任务使用。'
              : '草稿不影响现有规则；启用后影响引用此 Skill 的 Agent。'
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
        <Form form={form} layout="vertical" disabled={saving} onValuesChange={()=>setDirty(true)}>
          <Form.Item name="header" hidden><Input /></Form.Item>
          {source && mode !== 'create' && <Typography.Paragraph type="secondary">最后修改时间（北京时间）：{skillTime(source.updatedAt)}</Typography.Paragraph>}
          <Form.Item name="name" label="Skill 名称" rules={[{ required: true, whitespace: true, max: 200 }]}>
            <Input readOnly={mode === 'view'} disabled={templateLoading || saving} maxLength={200} />
          </Form.Item>
          <Form.Item name="description" label="Skill 描述" rules={[{ required: true, whitespace: true, max: 2000 }]}>
            <Input.TextArea readOnly={mode === 'view'} disabled={templateLoading || saving} autoSize={{ minRows: 2, maxRows: 5 }} maxLength={2000} />
          </Form.Item>
          <Form.Item
            name="code"
            label="Skill code"
            rules={tenantMode ? [] : [
              { required: true },
              {
                pattern: /^[a-z0-9]+(?:-[a-z0-9]+)*$/,
                message: '请输入小写 kebab-case',
              },
            ]}
          >
            <Input
              disabled={(mode === 'edit' && source?.revision !== 'NEW') || mode === 'view' || tenantMode}
            />
          </Form.Item>
          {(mode === 'create' || (source?.draftId && source.revision === 'NEW')) && (
            <Space wrap style={{ marginBottom: 16 }}>
              <TenantSkillTemplatePicker tenantId={tenantId} value={selectedTemplate} loading={templateLoading || saving}
                onCreate={(code) => {
                  if (dirty && !window.confirm('切换模板会替换当前草稿，是否继续？')) return;
                  void createTenantSkill(code);
                }} />
            </Space>
          )}
          {tenantMode && mode === 'create' && (
            <SkillFileImport disabled={saving || templateLoading}
              getDraft={fullDraft}
              onImport={applyDocument} />
          )}
          <Form.Item
            name="content"
            label="Skill 正文"
            rules={[{ validator: validateContent }]}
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
          {tenantId !== undefined && source && selectedTemplate && (mode === 'create' || mode === 'edit') && (
            <SkillFormatPanel key={`${tenantId}:${source.code}:${source.revision}`} tenant={tenantId} code={source.revision === 'NEW' || mode === 'create' ? selectedTemplate : source.code} revision={mode === 'create' ? 'NEW' : source.revision}
              text={formattedDraft} disabled={saving || templateLoading} change={applyDocument} />
          )}
          {tenantId !== undefined && source && !source.draftId && mode === 'edit' && !source.code.startsWith('variant-free-') && (source.templateCode ?? source.code) === 'short-drama-storyboard-production' && (
            <SkillOrganizePreview key={`${tenantId}:${mode}:${source.code}:${source.revision}`} tenant={tenantId} code={source.code} revision={source.revision}
              disabled={saving || templateLoading} draft={fullDraft}
              apply={(text, revision) => {
                // An existing project's selected Skill must survive a candidate trial unchanged.
                if (mode === 'edit') {
                  openEditor('create', { ...source, code: source.templateCode ?? source.code, revision: 'NEW' });
                }
                applyDocument(text);
                organizedRevision.current = revision;
              }} />
          )}
        </Form>
      </Drawer>
      <Modal open={Boolean(leaveAction)} title="退出前保存修改？" onCancel={()=>setLeaveAction(undefined)} footer={<Space>
        <Button disabled={saving} onClick={()=>setLeaveAction(undefined)}>继续编辑</Button>
        <Button disabled={saving} onClick={()=>{const action=leaveAction;setLeaveAction(undefined);setDirty(false);action?.();}}>不保存退出</Button>
        <Button type="primary" loading={saving} onClick={()=>void saveDraft(()=>{const action=leaveAction;setLeaveAction(undefined);action?.();})}>保存草稿并退出</Button>
      </Space>}><Typography.Paragraph>未启用的草稿可稍后继续编辑，不会出现在项目可选方案中。</Typography.Paragraph></Modal>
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
