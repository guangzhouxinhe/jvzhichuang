import {
  HistoryOutlined,
  DownOutlined,
  AppstoreOutlined,
  ThunderboltOutlined,
  PictureOutlined,
  ReloadOutlined,
  VideoCameraOutlined,
} from '@ant-design/icons';
import { useAccess, useModel } from '@umijs/max';
import { Alert, Button, Spin, Drawer } from 'antd';
import Stage, { FreeCanvas } from './Stage';
import { useEffect, useRef, useState } from 'react';
import { PointEstimateCancelledError } from '@/services/point-estimate';
import PointEstimateButton from '@/components/PointEstimateButton';
import {
  type CreationRecord,
  type CreationRequest,
  createCreation,
} from './api';
import CanvasProjects from './CanvasProjects';
import Composer from './Composer';
import {
  type CreationDraft,
  draftError,
  newDraft,
  requestFromDraft,
  reuseDraft,
} from './draft';
import styles from './index.module.css';
import Records from './Records';
import {
  type CreationMode,
  type CreationModel,
  loadCreationModels,
} from './service';

const labels = { IMAGE: '图片', VIDEO: '视频' };
const examples = {
  IMAGE:
    '雨后的城市街角，一家温暖的小咖啡馆，窗边透出柔和灯光，街道倒影，电影感构图。',
  VIDEO:
    '镜头缓缓推近雨夜的咖啡馆，窗边的人抬头望向街道，暖色灯光映在湿润的路面上。',
};
function Workspace({
  teamName,
  tenantId,
  userId,
}: {
  teamName: string;
  tenantId: number;
  userId: string;
}) {
  const [canvas, setCanvas] = useState(false);
  const [canvasBoard, setCanvasBoard] = useState<number>();
  const canvasStorageKey = `free-canvas:${tenantId}:${userId}`;
  const [open, setOpen] = useState(() =>
    new URLSearchParams(location.search).has('creation'),
  );
  const [result, setResult] = useState<CreationRecord>();
  const [mode, setMode] = useState<CreationMode>('IMAGE');
  const [models, setModels] = useState<CreationModel[]>([]);
  const [loading, setLoading] = useState(true);
  const [modelError, setModelError] = useState('');
  const [revision, setRevision] = useState(0);
  const [createdRecord, setCreatedRecord] = useState<CreationRecord>();
  const [drafts, setDrafts] = useState<Record<CreationMode, CreationDraft>>({
    IMAGE: newDraft(),
    VIDEO: newDraft(),
  });
  const [resets, setResets] = useState({ IMAGE: 0, VIDEO: 0 });
  const [notice, setNotice] = useState('');
  const [submitError, setSubmitError] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const busy = useRef(false);
  const lifetime = useRef(new AbortController());
  const attempts = useRef<
    Partial<
      Record<CreationMode, { fingerprint: string; payload: CreationRequest }>
    >
  >({});
  useEffect(() => {
    if (lifetime.current.signal.aborted)
      lifetime.current = new AbortController();
    const controller = lifetime.current;
    return () => controller.abort();
  }, []);
  useEffect(() => {
    const abort = new AbortController();
    setLoading(true);
    setModelError('');
    void loadCreationModels(abort.signal)
      .then((next) => {
        if (abort.signal.aborted) return;
        setModels(next);
        setDrafts(
          (current) =>
            Object.fromEntries(
              (['IMAGE', 'VIDEO'] as const).map((type) => [
                type,
                current[type].modelId
                  ? current[type]
                  : {
                      ...newDraft(
                        next.find((model) => model.serviceType === type),
                      ),
                      prompt: current[type].prompt,
                    },
              ]),
            ) as Record<CreationMode, CreationDraft>,
        );
      })
      .catch((failure) => {
        if (!abort.signal.aborted)
          setModelError(
            failure instanceof Error ? failure.message : '模型加载失败，请重试',
          );
      })
      .finally(() => {
        if (!abort.signal.aborted) setLoading(false);
      });
    return () => abort.abort();
  }, [revision]);
  const update = (
    type: CreationMode,
    value: CreationDraft | ((current: CreationDraft) => CreationDraft),
  ) => {
    setDrafts((current) => ({
      ...current,
      [type]: typeof value === 'function' ? value(current[type]) : value,
    }));
    setNotice('');
    setSubmitError('');
  };
  const submit = async () => {
    const signal = lifetime.current.signal;
    if (busy.current) return;
    const draft = drafts[mode];
    const model = models.find(
      (item) => item.id === draft.modelId && item.serviceType === mode,
    );
    const invalid = draftError(draft, model);
    if (invalid) {
      setSubmitError(invalid);
      return;
    }
    const candidate = requestFromDraft(draft, mode, '');
    const fingerprint = JSON.stringify(candidate);
    const attempt =
      attempts.current[mode]?.fingerprint === fingerprint
        ? attempts.current[mode]
        : {
            fingerprint,
            payload: { ...candidate, requestId: crypto.randomUUID() },
          };
    if (!attempt) return;
    attempts.current[mode] = attempt;
    busy.current = true;
    setSubmitting(true);
    setSubmitError('');
    setNotice('');
    try {
      const record = await createCreation(attempt.payload, signal);
      if (signal.aborted) return;
      delete attempts.current[mode];
      setResult(record);
      setCreatedRecord(record);
    } catch (failure) {
      if (!signal.aborted && !(failure instanceof PointEstimateCancelledError))
        setSubmitError(
          failure instanceof Error ? failure.message : '提交失败，请重试',
        );
    } finally {
      if (!signal.aborted) {
        busy.current = false;
        setSubmitting(false);
      }
    }
  };
  const reuse = async (record: CreationRecord) => {
    const signal = lifetime.current.signal;
    if (busy.current) throw new Error('请先完成当前生成确认');
    const latestModels = await loadCreationModels(signal);
    if (signal.aborted) return;
    const draft = reuseDraft(record, latestModels);
    setModels(latestModels);
    setMode(record.mediaType);
    setOpen(false);
    setCanvas(false);
    setResult(record);
    update(record.mediaType, draft);
    setResets((current) => ({
      ...current,
      [record.mediaType]: current[record.mediaType] + 1,
    }));
    setNotice('已回填参数和参考素材，请检查后点击生成');
  };
  return (
    <div className={styles.page}>
      <div className={styles.switcher} data-canvas={canvas}>
        <button
          type="button"
          aria-pressed={!canvas}
          onClick={() => {
            setCanvas(false);
            setCanvasBoard(undefined);
          }}
        >
          <ThunderboltOutlined aria-hidden="true" /> 生成
        </button>
        <button
          type="button"
          aria-pressed={canvas}
          onClick={() => {
            setCanvas(true);
            setCanvasBoard(undefined);
          }}
        >
          <AppstoreOutlined aria-hidden="true" /> 画布
        </button>
      </div>
      <button
        type="button"
        className={styles.history}
        onClick={() => setOpen(true)}
      >
        <HistoryOutlined aria-hidden="true" /> 创作历史
      </button>
      {canvas && canvasBoard === undefined && (
        <CanvasProjects storageKey={canvasStorageKey} onOpen={setCanvasBoard} />
      )}
      {canvas && canvasBoard !== undefined && (
        <FreeCanvas
          key={`${canvasStorageKey}:${canvasBoard}`}
          storageKey={canvasStorageKey}
          boardIndex={canvasBoard}
          onBack={setCanvasBoard}
        />
      )}
      <div className={styles.workspace} hidden={canvas}>
        {!canvas && (
          <Stage
            result={result}
            onClear={() => setResult(undefined)}
            onHistory={() => setOpen(true)}
            onReuse={reuse}
          />
        )}
        <section className={styles.editor} aria-label="创作设置">
          <div className={styles.editorBody}>
            <label className={`${styles.setting} ${styles.activeMode}`}>
              {mode === 'IMAGE' ? <PictureOutlined /> : <VideoCameraOutlined />}
              {labels[mode]}生成
              <DownOutlined />
              <select
                aria-label="生成类型"
                disabled={submitting}
                value={mode}
                onChange={(event) => {
                  setMode(event.target.value as CreationMode);
                  setSubmitError('');
                }}
              >
                <option value="IMAGE">图片生成</option>
                <option value="VIDEO">视频生成</option>
              </select>
            </label>
            {loading ? (
              <div className={styles.loading}>
                <Spin size="small" />
                正在加载可用模型…
              </div>
            ) : null}
            {modelError ? (
              <div className={styles.modelError}>
                <Alert type="error" title={modelError} />
                <Button
                  size="small"
                  icon={<ReloadOutlined aria-hidden="true" />}
                  onClick={() => setRevision((value) => value + 1)}
                >
                  重新加载模型
                </Button>
              </div>
            ) : null}
            {(['IMAGE', 'VIDEO'] as const).map((type) => (
              <fieldset
                key={`${type}-${resets[type]}`}
                id={`creation-panel-${type}`}
                className={styles.modePanel}
                aria-label={`${labels[type]}创作`}
                hidden={mode !== type}
              >
                <Composer
                  mode={type}
                  models={models.filter((item) => item.serviceType === type)}
                  loading={loading}
                  draft={drafts[type]}
                  onChange={(value) => update(type, value)}
                  example={examples[type]}
                  disabled={submitting}
                />
              </fieldset>
            ))}
            <div className={styles.editorFooter}>
              {submitError ? (
                <p role="alert" className={styles.error}>
                  {submitError}
                </p>
              ) : null}
              <PointEstimateButton
                tenantId={tenantId}
                operations={
                  draftError(
                    drafts[mode],
                    models.find(
                      (item) =>
                        item.id === drafts[mode].modelId &&
                        item.serviceType === mode,
                    ),
                  )
                    ? undefined
                    : [
                        {
                          url: '/api/free-creations',
                          data: requestFromDraft(
                            drafts[mode],
                            mode,
                            'button-point-estimate',
                          ),
                        },
                      ]
                }
                type="primary"
                icon={<ThunderboltOutlined />}
                compact
                size="large"
                aria-label={`生成${labels[mode]}`}
                loading={submitting}
                disabled={
                  loading || Boolean(modelError) || !drafts[mode].modelId
                }
                onClick={() => void submit()}
              >
                生成{labels[mode]}
              </PointEstimateButton>
            </div>
          </div>
        </section>
      </div>
      <Drawer
        forceRender
        title="创作历史"
        size="min(680px, 70vw)"
        open={open}
        onClose={() => setOpen(false)}
      >
        <Records
          onResult={setResult}
          resultId={result?.id}
          tenantId={tenantId}
          createdRecord={createdRecord}
          onReuse={reuse}
          teamName={teamName}
        />
      </Drawer>
      {notice ? (
        <p role="status" className={styles.successNotice}>
          {notice}
        </p>
      ) : null}
    </div>
  );
}
export default function FreeCreationPage() {
  const { initialState } = useModel('@@initialState');
  const access = useAccess();
  if (!access.canUseFreeCreation)
    return <Alert type="info" title="请先登录并选择有效的创作团队" />;
  if (!initialState?.currentTenantId)
    return <Alert type="info" title="请先选择创作团队" />;
  return (
    <Workspace
      userId={String(initialState.currentUser?.userid)}
      tenantId={initialState.currentTenantId}
      key={`${initialState.currentTenantId}-${initialState.currentUser?.userid}`}
      teamName={
        initialState.tenants?.find(
          (tenant) => tenant.id === initialState.currentTenantId,
        )?.name || '当前团队'
      }
    />
  );
}
