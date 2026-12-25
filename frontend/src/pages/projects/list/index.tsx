import {
  DeleteOutlined,
  MoreOutlined,
  PlusOutlined,
  TeamOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import {
  PageContainer,
} from '@ant-design/pro-components';
import { history, useAccess } from '@umijs/max';
import { App, Button, Empty, Pagination, Select, Tag } from 'antd';
import { useEffect, useRef, useState } from 'react';
import ProjectCoverImage from '@/components/ProjectCoverImage';
import { getCurrentTenantId } from '@/services/account-team/auth';
import type {
  Project,
  ProjectStatus,
  TenantMember,
} from '@/services/account-team/types';
import styles from './index.module.css';
import ProjectEditor from './ProjectEditor';
import {
  deleteProject,
  queryProjects,
  queryTenantMembers,
  updateProjectStatus,
} from './service';

const statusText: Record<ProjectStatus, string> = {
  NOT_STARTED: '未开始',
  IN_PROGRESS: '进行中',
  PAUSED: '已暂停',
  COMPLETED: '已完成',
  ARCHIVED: '已归档',
};

const statusColor: Record<ProjectStatus, string> = {
  NOT_STARTED: 'default',
  IN_PROGRESS: 'processing',
  PAUSED: 'warning',
  COMPLETED: 'success',
  ARCHIVED: 'default',
};

const formatCreatedAt = (createdAt?: string | null) => {
  if (!createdAt) return '创建时间未知';
  return `创建于 ${createdAt.slice(0, 10)}`;
};

const formatPoints = (points?: number | string | null) =>
  Number(points ?? 0).toLocaleString('zh-CN', { maximumFractionDigits: 2 });

const ProjectCard = ({
  project,
  members,
  onDone,
  onEditOpen,
}: {
  project: Project;
  members: TenantMember[];
  onDone: () => void;
  onEditOpen: () => void;
}) => {
  const { message, modal } = App.useApp();
  const canDelete = project.status === 'ARCHIVED' && project.capabilities.canDelete;
  const canManage = project.capabilities.canEdit || canDelete;
  const openProject = () =>
    history.push(`/projects/${project.id}/production-workbench/script`);

  const confirmProjectAction = async (action: '归档' | '删除') => {
    const deleting = action === '删除';
    const dialog = modal.confirm({
      centered: true,
      focusable: { autoFocusButton: 'cancel' },
      title: `${action}「${project.name}」？`,
      content: deleting
        ? '删除后，项目将从列表中移除。符合清理条件的生成图片和视频可能被后台删除，清理后无法恢复。'
        : '归档后可在「已归档」筛选中查看，部分编辑操作将受限。',
      okText: `确认${action}`,
      cancelText: '取消',
      okButtonProps: { danger: deleting },
      onOk: async () => {
        dialog.update({ keyboard: false, cancelButtonProps: { disabled: true } });
        try {
          if (deleting) {
            await deleteProject(project.id);
          } else {
            await updateProjectStatus(project.id, 'ARCHIVED');
          }
        } catch (error) {
          dialog.update({ keyboard: true, cancelButtonProps: { disabled: false } });
          throw error;
        }
        message.success(`项目已${action}`);
        onDone();
      },
    });
    await dialog;
  };

  return (
    <article className={styles.card}>
      <button
        className={styles.cardEntry}
        type="button"
        aria-label={`进入${project.name}`}
        onClick={openProject}
      >
        <div className={styles.coverFrame}>
          {project.coverUrl ? (
            <ProjectCoverImage
              native
              status={project.coverStatus}
              className={styles.cover}
              src={project.coverUrl}
              alt={`${project.name}封面`}
            />
          ) : (
            <div
              className={styles.coverPlaceholder}
              role="img"
              aria-label={`${project.name}封面`}
            >
              <span>{project.name.slice(0, 1)}</span>
            </div>
          )}
          <Tag className={styles.statusTag} color={statusColor[project.status]}>
            {statusText[project.status]}
          </Tag>
          {project.consumedPoints != null && (
            <span
              className={styles.pointBadge}
              title={`已消耗 ${formatPoints(project.consumedPoints)} 积分`}
              aria-label={`已消耗 ${formatPoints(project.consumedPoints)} 积分`}
            >
              <ThunderboltOutlined />
              {formatPoints(project.consumedPoints)}
            </span>
          )}
        </div>
        <div className={styles.cardBody}>
          <div className={styles.cardHeading}>
            <div className={styles.titleGroup}>
              <span className={styles.projectTitle}>{project.name}</span>
              <span
                className={styles.memberCount}
                role="status"
                aria-label={`${project.memberCount} 位成员`}
              >
                <TeamOutlined />
                {project.memberCount}
              </span>
            </div>
          </div>
          <div className={styles.metadata}>
            <span>{project.ownerName || '未设置负责人'}</span>
            <span>{formatCreatedAt(project.createdAt)}</span>
          </div>
        </div>
      </button>
      {canManage && (
        <details className={styles.moreMenu}>
          <summary aria-label={`${project.name}更多操作`}>
            <MoreOutlined />
          </summary>
          <div className={styles.menuPanel}>
            {project.capabilities.canEdit && (
              <ProjectEditor
                project={project}
                members={members}
                onDone={onDone}
                onOpen={onEditOpen}
              />
            )}
            {project.capabilities.canEdit && project.status !== 'ARCHIVED' && (
              <Button
                type="text"
                onClick={async () => {
                  if (project.status !== 'NOT_STARTED') {
                    await confirmProjectAction('归档');
                    return;
                  }
                  await updateProjectStatus(project.id, 'IN_PROGRESS');
                  message.success('项目状态已更新');
                  onDone();
                }}
              >
                {project.status === 'NOT_STARTED' ? '启动' : '归档'}
              </Button>
            )}
            {canDelete && (
              <Button
                type="text"
                danger
                icon={<DeleteOutlined />}
                onClick={() => void confirmProjectAction('删除')}
              >
                删除
              </Button>
            )}
          </div>
        </details>
      )}
    </article>
  );
};

const ProjectList = () => {
  const tenantId = getCurrentTenantId();
  const access = useAccess();
  const [members, setMembers] = useState<TenantMember[]>([]);
  const [projects, setProjects] = useState<Project[]>([]);
  const [loading, setLoading] = useState(false);
  const [current, setCurrent] = useState(1);
  const [pageSize, setPageSize] = useState(20);
  const [total, setTotal] = useState(0);
  const [statuses, setStatuses] = useState<ProjectStatus[]>(['NOT_STARTED', 'IN_PROGRESS']);
  const projectRequestId = useRef(0);

  const loadOptions = async () => {
    const memberResponse = tenantId
      ? await queryTenantMembers(tenantId)
      : { data: [] };
    setMembers(memberResponse.data as TenantMember[]);
  };

  const loadProjects = async (signal?: AbortSignal) => {
    const requestId = ++projectRequestId.current;
    setLoading(true);
    try {
      const response = await queryProjects({ current, pageSize, statuses: statuses.length ? statuses.join(',') : undefined }, signal);
      if (signal?.aborted || requestId !== projectRequestId.current) return;
      setProjects(response.data.data);
      setTotal(response.data.total);
    } finally {
      if (requestId === projectRequestId.current && !signal?.aborted) setLoading(false);
    }
  };

  useEffect(() => {
    setCurrent(1);
    setProjects([]);
    setTotal(0);
  }, [tenantId]);

  useEffect(() => {
    const controller = new AbortController();
    if (tenantId) void loadProjects(controller.signal).catch(() => {
      if (!controller.signal.aborted) setProjects([]);
    });
    return () => controller.abort();
  }, [tenantId, current, pageSize, statuses]);

  if (!tenantId) {
    return (
      <PageContainer>
        <Empty description="请先在我的团队中选择当前创作团队" />
      </PageContainer>
    );
  }

  return (
    <PageContainer title={false}>
      <div className={styles.toolbar}>
        <div>
          <h1 className={styles.title}>项目列表</h1>
          <span className={styles.count}>共 {total} 个项目</span>
        </div>
        <div className={styles.toolbarActions}>
          <Select<ProjectStatus[]>
            aria-label="项目状态"
            className={styles.statusFilter}
            mode="multiple"
            allowClear
            showSearch={false}
            placeholder="全部状态"
            value={statuses}
            options={(['NOT_STARTED', 'IN_PROGRESS', 'ARCHIVED'] as const).map(value => ({ value, label: statusText[value] }))}
            onChange={(values) => { setStatuses(values); setCurrent(1); }}
          />
          {access.canCreateProject && (
            <Button
              type="primary"
              icon={<PlusOutlined />}
              onClick={() => history.push('/short-drama-creation')}
            >
              创建项目
            </Button>
          )}
        </div>
      </div>
      {loading ? (
        <div className={styles.loading}>加载项目中...</div>
      ) : projects.length ? (
        <div className={styles.grid}>
          {projects.map((project) => (
            <ProjectCard
              key={project.id}
              project={project}
              members={members}
              onDone={() => void loadProjects()}
              onEditOpen={() => {
                void loadOptions();
              }}
            />
          ))}
        </div>
      ) : (
        <Empty
          description={total > 0 ? '当前页暂无项目' : statuses.length ? '暂无符合所选状态的项目' : access.canCreateProject ? '创建你的第一个短剧项目' : '暂无项目，请联系团队管理员创建项目'}
        >
          {total === 0 && statuses.length === 0 && access.canCreateProject && (
            <>
              <p>从一个故事想法开始，逐步完成剧本、分镜和成片。</p>
              <Button type="primary" icon={<PlusOutlined />} onClick={() => history.push('/short-drama-creation')}>
                创建第一个项目
              </Button>
            </>
          )}
        </Empty>
      )}
      <Pagination
        align="end"
        current={current}
        pageSize={pageSize}
        total={total}
        hideOnSinglePage
        disabled={loading}
        showSizeChanger
        onChange={(page, size) => { setCurrent(page); setPageSize(size); }}
        style={{ marginTop: 20 }}
      />
    </PageContainer>
  );
};

export default ProjectList;
