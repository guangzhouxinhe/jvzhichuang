import {
  ArrowLeftOutlined,
  ArrowRightOutlined,
  BookOutlined,
  EditOutlined,
  RobotOutlined,
  SettingOutlined,
  SplitCellsOutlined,
  VideoCameraOutlined,
} from '@ant-design/icons';
import { history, Outlet, useLocation, useParams } from '@umijs/max';
import { App, Button, Flex, Input, Modal, Result, Spin, Typography } from 'antd';
import { useEffect, useMemo, useState } from 'react';
import { createPortal } from 'react-dom';
import DownloadCenterEntry from '@/components/SidebarAccount/DownloadCenterEntry';
import { getCurrentTenantId } from '@/services/account-team/auth';
import { queryTeamPointAccount } from '@/services/account-team/points';
import { subscribePointRefresh } from '@/utils/point-refresh';
import type { Project } from '@/services/account-team/types';
import { queryProjectMetadata, updateProject } from '@/services/account-team/project';
import { formatPoints } from '@/utils/points';
import { queryScriptContent } from './service';
import ProjectAiConfigPage from './ai-config';
import actionStyles from './WorkbenchActions.module.css';

const topSteps = [
  { key: 'script', label: '剧本', icon: <BookOutlined /> },
  { key: 'settings', label: '设定', icon: <SettingOutlined /> },
  { key: 'storyboard', label: '分镜', icon: <SplitCellsOutlined /> },
  { key: 'video', label: '视频', icon: <VideoCameraOutlined /> },
] as const;

const stepPaths = {
  script: 'script',
  settings: 'settings',
  storyboard: 'storyboard',
  video: 'video',
} as const;

export type ProductionWorkbenchOutletContext = {
  project?: Project;
  footerActionHost?: HTMLElement | null;
  setSettingsActionHost?: (host: HTMLDivElement | null) => void;
};

const ProductionWorkbench = () => {
  const params = useParams<{ id: string }>();
  const location = useLocation();
  const projectId = Number(params.id);
  const { message } = App.useApp();
  const [project, setProject] = useState<Project>();
  const [pointBalance, setPointBalance] = useState<number>();
  const [forbidden, setForbidden] = useState(false);
  const [aiConfigOpen, setAiConfigOpen] = useState(false);
  const [sourceOpen, setSourceOpen] = useState(false);
  const [sourceLoading, setSourceLoading] = useState(false);
  const [sourceContent, setSourceContent] = useState('');
  const [renameOpen, setRenameOpen] = useState(false);
  const [projectName, setProjectName] = useState('');
  const [renaming, setRenaming] = useState(false);
  const [footerActionHost, setFooterActionHost] = useState<HTMLDivElement | null>(null);
  const [settingsActionHost, setSettingsActionHost] = useState<HTMLDivElement | null>(null);

  useEffect(() => {
    if (!projectId) {
      return;
    }
    let active = true;
    setProject(undefined);
    setForbidden(false);
    queryProjectMetadata(projectId)
      .then((response) => {
        if (active) {
          setProject(response.data);
        }
      })
      .catch((error: { response?: { status?: number } }) => {
        if (active) {
          if (error.response?.status === 403) {
            setForbidden(true);
          } else {
            message.error('制作台加载失败');
          }
        }
      });
    return () => {
      active = false;
    };
  }, [projectId]);

  useEffect(() => {
    const tenantId = getCurrentTenantId();
    if (!tenantId) {
      return;
    }
    let active = true;
    let requestId = 0;
    const refresh = () => {
      const currentRequest = ++requestId;
      return queryTeamPointAccount(tenantId)
        .then((response) => {
          if (active && currentRequest === requestId) {
            setPointBalance(response.data?.balance);
          }
        })
        .catch(() => {
          if (active && currentRequest === requestId) {
            setPointBalance(undefined);
          }
        });
    };
    void refresh();
    const unsubscribe = subscribePointRefresh(refresh);
    return () => {
      active = false;
      unsubscribe();
    };
  }, []);

  const activeStep = useMemo(() => {
    const matched = topSteps.find((step) =>
      location.pathname.includes(`/production-workbench/${step.key}`),
    );
    return matched?.key || 'storyboard';
  }, [location.pathname]);

  const boundedWorkspace = activeStep === 'settings' || activeStep === 'storyboard' || activeStep === 'video';

  const nextStep = activeStep === 'script' ? 'settings' : activeStep === 'settings' ? 'storyboard' : undefined;

  const openSource = async () => {
    setSourceOpen(true);
    setSourceLoading(true);
    try {
      const response = await queryScriptContent(projectId);
      setSourceContent(response.data?.content || '暂无剧本原文');
    } catch {
      setSourceContent('剧本原文加载失败');
      message.error('剧本原文加载失败');
    } finally {
      setSourceLoading(false);
    }
  };

  const saveProjectName = async () => {
    if (!project || !projectName.trim()) return;
    setRenaming(true);
    try {
      const response = await updateProject(project.id, {
        name: projectName.trim(),
        code: project.code,
        description: project.description || undefined,
        coverUrl: project.coverUrl || undefined,
        coverSource: project.coverSource || undefined,
        ownerId: project.ownerId,
        startDate: project.startDate || undefined,
        endDate: project.endDate || undefined,
        aspectRatio: project.aspectRatio || undefined,
        videoResolution: project.videoResolution || undefined,
        videoGenerateAudio: project.videoGenerateAudio ?? undefined,
        videoWatermark: project.videoWatermark ?? undefined,
        fileFormat: project.fileFormat || undefined,
        scriptType: project.scriptType || undefined,
        breakdownStrength: project.breakdownStrength || undefined,
        visualStyle: project.visualStyle || undefined,
      });
      setProject(response.data);
      setRenameOpen(false);
      message.success('项目名称已更新');
    } catch {
      message.error('项目名称更新失败');
    } finally {
      setRenaming(false);
    }
  };

  if (!projectId) {
    return null;
  }

  if (forbidden) {
    return (
      <Result
        status="403"
        title="无权访问该项目"
        subTitle="当前账号没有该项目的访问权限。"
        extra={<Button onClick={() => history.push('/projects/list')}>返回项目列表</Button>}
      />
    );
  }

  return (
    <div className="flow-workbench" style={{ minHeight: boundedWorkspace ? 0 : '100vh', height: boundedWorkspace ? 'calc(100dvh - 32px)' : undefined, display: boundedWorkspace ? 'grid' : undefined, gridTemplateRows: boundedWorkspace ? 'auto minmax(0, 1fr)' : undefined, overflow: boundedWorkspace ? 'hidden' : undefined, background: 'var(--app-color-bg-layout)' }}>
      <header
        style={{
          minHeight: 68,
          boxSizing: 'border-box',
          overflowX: boundedWorkspace ? 'auto' : undefined,
          background: 'linear-gradient(100deg, #101b29, #101821 56%, #102428)',
          borderBottom: '1px solid var(--app-color-border)',
          display: 'flex',
          flexWrap: 'wrap',
          gap: 12,
          alignItems: 'center',
          justifyContent: 'space-between',
          padding: '8px 16px',
        }}
      >
        <Flex align="center" gap={12}>
          <Button
            type="text"
            icon={<ArrowLeftOutlined />}
            onClick={() => history.push('/projects/list')}
            aria-label="返回"
            style={{ paddingInline: 0 }}
          />
          <div>
            <Flex align="center" gap={6}>
              <Typography.Text strong style={{ fontSize: 15 }}>
                {project?.name || '项目'}
              </Typography.Text>
              {project?.capabilities?.canEdit && (
                <Button
                  type="text"
                  size="small"
                  icon={<EditOutlined />}
                  aria-label="编辑项目名"
                  style={{ paddingInline: 2, height: 20 }}
                  onClick={() => {
                    setProjectName(project?.name || '');
                    setRenameOpen(true);
                  }}
                />
              )}
            </Flex>
          <div style={{ marginTop: 5, color: 'var(--app-color-text-secondary)', fontSize: 13 }}>
            <span style={{ marginRight: 12 }}>
              {project?.aspectRatio || '-'}
            </span>
            <span style={{ marginRight: 12 }}>
              {project?.videoResolution || '720p'}
            </span>
            <span style={{ marginRight: 12 }}>
              {project?.visualStyleVersion === 'V2' ? '画风 2.0' : '画风 1.0'}
            </span>
            <span style={{ marginRight: 12 }}>
              {project?.visualStyle || '-'}
            </span>
              <Button
                type="link"
                size="small"
                icon={<BookOutlined />}
                style={{ padding: 0, height: 'auto' }}
                onClick={openSource}
              >
                  查看原文
              </Button>
              {project?.effectivePermissions?.some((code) => ['MENU:PROJECTS', 'MENU:SHORT_DRAMA_CREATION'].includes(code)) && (
                <Button
                  type="link"
                  size="small"
                  icon={<RobotOutlined />}
                  aria-label="AI 模型"
                  style={{ padding: 0, height: 'auto', marginLeft: 10 }}
                  onClick={() => setAiConfigOpen(true)}
                >
                  AI 模型
                </Button>
              )}
            </div>
          </div>
        </Flex>

        <Flex align="center" gap={0} style={{ flex: '0 0 auto', maxWidth: '100%', overflowX: 'auto' }}>
          {topSteps.map((step, index) => {
            const active = step.key === activeStep;
            return (
              <div
                key={step.key}
                style={{ display: 'flex', alignItems: 'center' }}
              >
                <button
                  type="button"
                  aria-label={step.label}
                  onClick={() =>
                    history.push(
                      `/projects/${projectId}/production-workbench/${stepPaths[step.key]}`,
                    )
                  }
                  style={{
                    width: 72,
                    height: 44,
                    borderRadius: 22,
                    border: active ? '1px solid var(--app-color-primary)' : '1px solid var(--app-color-border-secondary)',
                    color: active ? 'var(--app-color-primary)' : 'var(--app-color-text)',
                    display: 'flex',
                    flexDirection: 'column',
                    alignItems: 'center',
                    justifyContent: 'center',
                    background: active ? 'var(--app-color-primary-bg)' : 'var(--app-color-bg-container)',
                    fontSize: 12,
                    boxShadow: active
                      ? '0 0 0 1px rgb(82 82 255 / 8%)'
                      : 'none',
                    cursor: 'pointer',
                  }}
                >
                  <span style={{ height: 16, lineHeight: '16px' }}>{step.icon}</span>
                  <span style={{ marginTop: 1 }}>{step.label}</span>
                </button>
                {index < topSteps.length - 1 && (
                  <div style={{ width: 18, height: 1, background: 'var(--app-color-border-secondary)' }} />
                )}
              </div>
            );
          })}
        </Flex>

        <Flex align="center" gap={12}>
        <DownloadCenterEntry />
        <button
          type="button"
          aria-label={`团队积分 ${pointBalance == null ? '-' : formatPoints(pointBalance)}，前往充值中心`}
          onClick={() => history.push('/recharge')}
          style={{
            minWidth: 96,
            height: 32,
            border: 0,
            padding: '0 12px',
            borderRadius: 8,
            background: 'var(--app-color-primary-bg)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            color: 'var(--app-color-text-secondary)',
            fontFamily: 'inherit',
            fontSize: 14,
            fontWeight: 600,
            cursor: 'pointer',
          }}
        >
          ✦ {pointBalance == null ? '-' : formatPoints(pointBalance)}
        </button>
        </Flex>
      </header>

      <main
        style={{
          margin: '0 auto',
          width: '100%',
          maxWidth: 1880,
          minWidth: boundedWorkspace ? 0 : 1100,
          boxSizing: 'border-box',
          padding: boundedWorkspace ? 0 : '0 0 72px',
          height: boundedWorkspace ? '100%' : undefined,
          minHeight: boundedWorkspace ? 0 : 'calc(100vh - 100px)',
        }}
      >
        <Outlet context={{ project, footerActionHost, setSettingsActionHost }} />
      </main>

      <Modal title="项目 AI 模型" open={aiConfigOpen} footer={null} width={640} destroyOnHidden onCancel={() => setAiConfigOpen(false)}>
        <ProjectAiConfigPage embedded onCancel={() => setAiConfigOpen(false)} />
      </Modal>
      <Modal title="剧本原文" open={sourceOpen} footer={null} width={860} onCancel={() => setSourceOpen(false)}>
        <Spin spinning={sourceLoading}>
          <Typography.Paragraph style={{ maxHeight: '60vh', overflow: 'auto', margin: 0, whiteSpace: 'pre-wrap' }}>
            {sourceContent}
          </Typography.Paragraph>
        </Spin>
      </Modal>
      <Modal title="编辑项目名称" open={renameOpen} okText="保存" confirmLoading={renaming} okButtonProps={{ disabled: !projectName.trim() }} onOk={saveProjectName} onCancel={() => setRenameOpen(false)}>
        <Input aria-label="项目名称" value={projectName} onChange={(event) => setProjectName(event.target.value)} onPressEnter={saveProjectName} autoFocus />
      </Modal>

      {nextStep ? (() => {
        const actions = (
          <section
            className={`${actionStyles.actions} ${activeStep === 'settings' ? settingsActionHost ? actionStyles.anchored : actionStyles.centered : actionStyles.rightAligned}`}
            aria-label="工作台操作"
          >
            {activeStep === 'settings' ? (
              <div ref={setFooterActionHost} className={actionStyles.actionHost} />
            ) : null}
            <Button
              type="primary"
              icon={<ArrowRightOutlined />}
              onClick={() => history.push(`/projects/${projectId}/production-workbench/${stepPaths[nextStep]}`)}
              style={{
                height: 44,
                minWidth: 140,
                paddingInline: 20,
                borderRadius: 22,
                background: 'var(--flow-shine)',
                boxShadow: '0 10px 24px rgba(17, 17, 17, 0.22)',
              }}
            >
              进入下一步
            </Button>
          </section>
        );
        return activeStep === 'settings' && settingsActionHost
          ? createPortal(actions, settingsActionHost)
          : actions;
      })() : null}

      <div
        style={{
          position: 'fixed',
          left: 0,
          right: 0,
          bottom: 0,
          height: 32,
          background: 'var(--app-color-bg-container)',
          borderTop: '1px solid var(--app-color-border-secondary)',
          color: 'var(--app-color-text-tertiary)',
          textAlign: 'center',
          lineHeight: '32px',
          fontSize: 12,
        }}
      >
        平台内容均由人工智能模型生成，不代表平台立场
      </div>
    </div>
  );
};

export default ProductionWorkbench;
