import { PageContainer } from '@ant-design/pro-components';
import { useAccess } from '@umijs/max';
import { Tabs } from 'antd';
import { useMemo, useState } from 'react';
import PointsReport from '../../commercial/PointsReport';
import OperationsPage from '../../operations';
import ConcurrencyConfigPage from '../concurrency-config';
import AiCallLogsPage from '../logs';
import PlatformModelsPage from '../platform-models';
import PlatformProvidersPage from '../providers';
import WorkflowAgentsPage from '../workflow-agents';
import WorkflowSkillsPage, {
  TenantWorkflowSkillsPage,
} from '../workflow-skills';
import { useStyles } from './index.style';

type ModelManagementTab =
  | 'providers'
  | 'models'
  | 'logs'
  | 'workflow-agents'
  | 'workflow-skills'
  | 'tenant-workflow-skills';

const leaveSkillEditor = (action:()=>void) => {
  if(window.dispatchEvent(new CustomEvent('workflow-skill-leave',{cancelable:true,detail:action}))) action();
};

const ModelManagementPage = () => {
  const access = useAccess();
  const { styles } = useStyles();
  const items = useMemo(() => {
    const tabs = [] as Array<{
      key: ModelManagementTab;
      label: string;
      children: React.ReactNode;
    }>;
    if (access.canViewPlatformAiProviders) {
      tabs.push({
        key: 'providers',
        label: '模型服务商',
        children: <PlatformProvidersPage />,
      });
    }
    if (access.canViewPlatformAiModels) {
      tabs.push({
        key: 'models',
        label: 'AI 大模型',
        children: <PlatformModelsPage />,
      });
    }
    if (access.canViewAiCallLogs) {
      tabs.push({
        key: 'logs',
        label: '调用日志',
        children: <AiCallLogsPage />,
      });
    }
    if (access.canViewWorkflowAgents) {
      tabs.push({
        key: 'workflow-agents',
        label: 'Agent 管理',
        children: <WorkflowAgentsPage />,
      });
    }
    if (access.canViewWorkflowSkills) {
      tabs.push({
        key: 'workflow-skills',
        label: 'Skill 管理',
        children: <WorkflowSkillsPage />,
      });
    }
    if (access.canViewTenantWorkflowSkills) {
      tabs.push({
        key: 'tenant-workflow-skills',
        label: '团队 Skill',
        children: <TenantWorkflowSkillsPage />,
      });
    }
    return tabs;
  }, [
    access.canViewAiCallLogs,
    access.canViewPlatformAiModels,
    access.canViewPlatformAiProviders,
    access.canViewWorkflowAgents,
    access.canViewWorkflowSkills,
    access.canViewTenantWorkflowSkills,
  ]);
  const [activeKey, setActiveKey] = useState<ModelManagementTab>();
  const selectedKey = items.some((item) => item.key === activeKey)
    ? activeKey
    : items[0]?.key;
  const [activeModule, setActiveModule] = useState<string>();
  const [activeSystemTab, setActiveSystemTab] = useState<string>();
  const systemItems = [
    ...(access.canViewPlatformAiConcurrency
      ? [{ key: 'concurrency-config', label: '并行配置', children: <ConcurrencyConfigPage /> }]
      : []),
    ...(access.canViewOperations
      ? [{ key: 'operations', label: '运维中心', children: <OperationsPage />, destroyOnHidden: true }]
      : []),
  ];
  const selectedSystemTab = systemItems.some((item) => item.key === activeSystemTab)
    ? activeSystemTab
    : systemItems[0]?.key;
  const modules = [
    ...(selectedKey
      ? [
          {
            key: 'model-management',
            label: '大模型管理',
            children: (
              <Tabs
                aria-label="大模型管理功能"
                className={styles.functions}
                activeKey={selectedKey}
                items={items}
                tabBarGutter={10}
                onChange={(tab) => leaveSkillEditor(()=>setActiveKey(tab as ModelManagementTab))}
              />
            ),
          },
        ]
      : []),
    ...(access.canViewCommercial
      ? [{ key: 'billing', label: '计费报表', children: <PointsReport />, destroyOnHidden: true }]
      : []),
    ...(selectedSystemTab
      ? [
          {
            key: 'system-management',
            label: '系统管理',
            destroyOnHidden: true,
            children: (
              <Tabs
                aria-label="系统管理功能"
                className={styles.functions}
                activeKey={selectedSystemTab}
                onChange={(tab)=>leaveSkillEditor(()=>setActiveSystemTab(tab))}
                items={systemItems}
              />
            ),
          },
        ]
      : []),
  ];
  const selectedModule = modules.some((item) => item.key === activeModule)
    ? activeModule
    : modules[0]?.key;

  if (!selectedModule) return null;

  return (
    <PageContainer pageHeaderRender={false} childrenContentStyle={{ paddingTop: 24 }}>
      <Tabs
        aria-label="管理后台模块"
        className={styles.modules}
        activeKey={selectedModule}
        onChange={(tab)=>leaveSkillEditor(()=>setActiveModule(tab))}
        items={modules}
      />
    </PageContainer>
  );
};

export default ModelManagementPage;
