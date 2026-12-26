import {
  AimOutlined,
  AppstoreOutlined,
  InboxOutlined,
  TagOutlined,
  DownOutlined,
  BulbOutlined,
  LoadingOutlined,
  ThunderboltOutlined,
} from '@ant-design/icons';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { explainAiError } from '@/utils/ai-error-message';
import type { CreationParameters } from './api';
import {
  type CreationDraft,
  editSource,
  imageCountOptions,
  newDraft,
  rebind,
  referenceTags,
  mentionPattern,
} from './draft';
import styles from './index.module.css';
import { polishPrompt } from './prompt-polish';
import ReferenceFiles, { type ReferenceDraft } from './ReferenceFiles';
import type { CreationMode, CreationModel } from './service';

const qualityLabels: Record<string, string> = {
  auto: '自动',
  low: '低',
  medium: '中',
  high: '高质量',
  xhigh: '超高',
  max: '最高',
};
export default function Composer({
  mode,
  models,
  loading,
  draft,
  onChange,
  example,
  disabled,
}: {
  mode: CreationMode;
  models: CreationModel[];
  loading: boolean;
  draft: CreationDraft;
  onChange: (
    draft: CreationDraft | ((current: CreationDraft) => CreationDraft),
  ) => void;
  example: string;
  disabled?: boolean;
}) {
  const pasteTarget = useRef<HTMLFieldSetElement>(null);
  const [rail, setRail] = useState<HTMLDivElement | null>(null);
  const [height, setHeight] = useState(0);
  const input = useRef<HTMLTextAreaElement>(null);
  const mirror = useRef<HTMLDivElement>(null);
  const add = useRef<HTMLDetailsElement>(null);
  const [mention, setMention] = useState(false);
  const [preview, setPreview] = useState<ReferenceDraft>();
  const tags = referenceTags(draft.references);
  const byTag = new Map(draft.references.map((ref) => [tags.get(ref.id), ref]));
  useLayoutEffect(() => {
    if (
      !mirror.current ||
      !input.current ||
      typeof ResizeObserver === 'undefined'
    )
      return;
    const measure = mirror.current;
    const text = input.current;
    const observer = new ResizeObserver(() => {
      if (rail) setHeight(rail.clientHeight);
      text.style.height = `${measure.offsetHeight}px`;
    });
    if (rail) observer.observe(rail);
    observer.observe(measure);
    return () => observer.disconnect();
  }, [rail]);
  function insert(item: ReferenceDraft) {
    const node = input.current;
    if (!node || disabled) return;
    const start = node.selectionStart;
    const before = draft.prompt.slice(0, start).replace(/@$/, '');
    const prefix = `${before}${tags.get(item.id)} `;
    const prompt = prefix + draft.prompt.slice(node.selectionEnd);
    onChange({ ...draft, prompt });
    setMention(false);
    requestAnimationFrame(() => {
      node.focus();
      node.setSelectionRange(prefix.length, prefix.length);
    });
  }
  const [polishing, setPolishing] = useState(false);
  const [polishError, setPolishError] = useState('');
  const [polishedPrompt, setPolishedPrompt] = useState<string>();
  const [polishUndoPrompt, setPolishUndoPrompt] = useState<string>();
  const polishRequest = useRef<AbortController | null>(null);
  useEffect(() => {
    setPolishing(false);
    setPolishError('');
    return () => {
      polishRequest.current?.abort();
      polishRequest.current = null;
    };
  }, [draft.prompt, draft.modelId, disabled]);
  const polish = async () => {
    if (polishRequest.current || disabled || !draft.prompt.trim()) return;
    const controller = new AbortController();
    polishRequest.current = controller;
    setPolishing(true);
    setPolishError('');
    try {
      const prompt = await polishPrompt(draft.prompt, mode, controller.signal);
      if (!controller.signal.aborted) {
        setPolishedPrompt(prompt);
      }
    } catch (failure) {
      if (!controller.signal.aborted) {
        setPolishError(
          explainAiError(
            failure instanceof Error ? failure.message : '',
            '润色失败，请重试。',
          ),
        );
      }
    } finally {
      if (polishRequest.current === controller) {
        polishRequest.current = null;
        setPolishing(false);
      }
    }
  };
  const selected = models.find((model) => model.id === draft.modelId);
  const source = editSource(draft, selected);
  const editing = source && draft.parameters.videoEdit !== false;
  const setParameters = (parameters: Partial<CreationParameters>) =>
    onChange({ ...draft, parameters: { ...draft.parameters, ...parameters } });
  const setReferences = (
    kind: ReferenceDraft['kind'],
    values: ReferenceDraft[],
  ) =>
    onChange((current) => {
      const references = (['image', 'video', 'audio'] as const).flatMap(
        (type) =>
          type === kind
            ? values
            : current.references.filter((ref) => ref.kind === type),
      );
      return {
        ...current,
        references,
        parameters:
          current.parameters.videoEdit !== undefined &&
          references.filter((r) => r.kind === 'video').length !== 1
            ? { ...current.parameters, videoEdit: undefined }
            : current.parameters,
        prompt: rebind(current.prompt, current.references, references),
      };
    });
  const kinds = (['image', 'video', 'audio'] as const).filter(
    (kind) =>
      selected &&
      ((mode === 'IMAGE' && kind === 'image') ||
        (selected.references[kind] &&
          selected.references[kind]?.maxCount !== 0)),
  );
  return (
    <fieldset
      ref={pasteTarget}
      className={styles.composerFields}
      disabled={disabled}
    >
      <div className={styles.field}>
        <label
          className={styles.fieldLabel}
          htmlFor={`free-creation-model-${mode}`}
        >
          生成模型
          {selected?.isDefault ? (
            <span className={styles.modelDefault}>系统默认</span>
          ) : null}
        </label>
        <label
          className={styles.setting}
          title={selected?.description || selected?.name || '未启用模型'}
        >
          <InboxOutlined aria-hidden="true" />
          <span>{selected?.name || (loading ? '正在加载' : '未启用模型')}</span>
          <DownOutlined aria-hidden="true" />
          <select
            id={`free-creation-model-${mode}`}
            aria-label="生成模型"
            disabled={loading || !models.length}
            value={draft.modelId ?? ''}
            onChange={(event) => {
              const model = models.find(
                (item) => item.id === Number(event.target.value),
              );
              onChange({
                ...newDraft(model),
                prompt: rebind(draft.prompt, draft.references, []),
                suppressSubtitles: draft.suppressSubtitles,
              });
            }}
          >
            {!models.length ? (
              <option value="">
                {loading
                  ? '正在读取模型…'
                  : `暂无已启用的${mode === 'IMAGE' ? '图片' : '视频'}模型`}
              </option>
            ) : (
              models.map((model) => (
                <option key={model.id} value={model.id}>
                  {model.name}
                </option>
              ))
            )}
          </select>
        </label>
        {selected?.description ? (
          <p className={styles.modelDescription}>{selected.description}</p>
        ) : null}
      </div>
      <div className={styles.writing}>
        {kinds.length > 0 ? (
          <div
            className={styles.materials}
            data-filled={!!draft.references.length}
          >
            <details
              ref={add}
              onBlur={(event) => {
                if (!event.currentTarget.contains(event.relatedTarget))
                  event.currentTarget.open = false;
              }}
            >
              <summary>
                <b>+</b>添加素材
              </summary>
              <div
                className={styles.sources}
                key={selected?.id}
                onClick={(e) => {
                  if ((e.target as HTMLElement).closest('button,input')) {
                    if (add.current) add.current.open = false;
                  }
                }}
              >
                {kinds.map((kind) => (
                  <ReferenceFiles
                    key={kind}
                    kind={kind}
                    rail={rail}
                    onMention={insert}
                    pasteTarget={pasteTarget}
                    constraints={selected?.references[kind]}
                    initialReferences={draft.references.filter(
                      (ref) => ref.kind === kind,
                    )}
                    onChange={(refs) => setReferences(kind, refs)}
                    disabled={disabled}
                  />
                ))}
              </div>
            </details>
            <div
              className={styles.rail}
              ref={setRail}
              data-compact={draft.references.length * 76 - 6 > height}
            />
          </div>
        ) : (
          <div className={styles.materials}>
            <button
              type="button"
              className={styles.emptyAdd}
              disabled
              title={selected ? '当前模型仅支持文字' : '请先启用模型'}
            >
              <b>+</b>添加素材
            </button>
          </div>
        )}
        <div className={styles.promptBox}>
          <div className={styles.fieldLabel}>
            <label htmlFor={`free-creation-prompt-${mode}`}>创意描述</label>
            <button
              type="button"
              disabled={!kinds.length}
              onMouseDown={(e) => e.preventDefault()}
              onClick={() => {
                if (!draft.references.length) {
                  add.current?.querySelector('summary')?.click();
                  return;
                }
                input.current?.focus();
                setMention(!mention);
              }}
            >
              <span>@</span> 引用素材
            </button>
            <button
              type="button"
              className={styles.polishButton}
              disabled={disabled || polishing || !draft.prompt.trim()}
              onClick={() => void polish()}
            >
              {polishing ? (
                <LoadingOutlined aria-hidden="true" />
              ) : (
                <ThunderboltOutlined aria-hidden="true" />
              )}
              {polishing ? '润色中…' : 'AI润色'}
            </button>
            {polishedPrompt ? (
              <span role="status">
                已生成优化结果
                <button
                  type="button"
                  onClick={() => {
                    setPolishUndoPrompt(draft.prompt);
                    onChange((current) => ({
                      ...current,
                      prompt: polishedPrompt,
                    }));
                    setPolishedPrompt(undefined);
                  }}
                >
                  应用
                </button>
                <button type="button" onClick={() => setPolishedPrompt(undefined)}>
                  放弃
                </button>
              </span>
            ) : null}
            {polishUndoPrompt ? (
              <button
                type="button"
                onClick={() => {
                  onChange((current) => ({
                    ...current,
                    prompt: polishUndoPrompt,
                  }));
                  setPolishUndoPrompt(undefined);
                }}
              >
                撤销润色
              </button>
            ) : null}
          </div>
          <div className={styles.textArea}>
            <div ref={mirror} aria-hidden="true" className={styles.mirror}>
              {draft.prompt
                .split(new RegExp(`(${mentionPattern.source})`, 'g'))
                .map((part, i) =>
                  byTag.has(part) ? (
                    <button
                      type="button"
                      // biome-ignore lint/suspicious/noArrayIndexKey: stateless text mirror may repeat a tag
                      key={`${i}:${part}`}
                      tabIndex={-1}
                      onClick={() => setPreview(byTag.get(part))}
                    >
                      {part}
                    </button>
                  ) : (
                    part
                  ),
                )}
              {'\u200b'}
            </div>
            <textarea
              ref={input}
              id={`free-creation-prompt-${mode}`}
              aria-label="创意描述"
              value={draft.prompt}
              onScroll={(e) => {
                if (mirror.current)
                  mirror.current.style.transform = `translateY(${-e.currentTarget.scrollTop}px)`;
              }}
              onBlur={() => setMention(false)}
              onKeyDown={(e) => {
                if (e.nativeEvent.isComposing) return;
                if (e.key === 'Escape') setMention(false);
                if (mention && e.key === 'Enter' && draft.references.length) {
                  e.preventDefault();
                  insert(draft.references[0]);
                  return;
                }
                const { selectionStart: start, selectionEnd: end } =
                  e.currentTarget;
                if (start !== end || !['Backspace', 'Delete'].includes(e.key))
                  return;
                for (const match of draft.prompt.matchAll(mentionPattern)) {
                  const at = match.index;
                  const last = at + match[0].length;
                  const pos = e.key === 'Delete' ? start : start - 1;
                  if (pos >= at && pos < last && byTag.has(match[0])) {
                    e.preventDefault();
                    onChange({
                      ...draft,
                      prompt:
                        draft.prompt.slice(0, at) + draft.prompt.slice(last),
                    });
                    requestAnimationFrame(() =>
                      input.current?.setSelectionRange(at, at),
                    );
                    break;
                  }
                }
              }}
              onChange={({ target }) => {
                setMention(target.value[target.selectionStart - 1] === '@');
                onChange({ ...draft, prompt: target.value });
              }}
              placeholder={
                mode === 'IMAGE'
                  ? '写下你的画面构想…'
                  : '描述画面中的动作、镜头运动与节奏…'
              }
            />
          </div>
          {mention && draft.references.length > 0 && (
            <div className={styles.suggestions}>
              {draft.references.map((item) => (
                <button
                  type="button"
                  key={item.id}
                  onMouseDown={(e) => e.preventDefault()}
                  onClick={() => insert(item)}
                >
                  {tags.get(item.id)} · {item.name}
                </button>
              ))}
            </div>
          )}
          {preview && (
            <dialog
              className={styles.lightbox}
              ref={(node) => {
                if (node && !node.open) node.showModal();
              }}
              onClose={() => setPreview(undefined)}
              onClick={(e) => {
                if (e.target === e.currentTarget) e.currentTarget.close();
              }}
            >
              <button type="button" onClick={() => setPreview(undefined)}>
                关闭
              </button>
              {preview.kind === 'image' ? (
                <img src={preview.url} alt={preview.name} />
              ) : preview.kind === 'video' ? (
                <video controls src={preview.url}>
                  <track
                    kind="captions"
                    src="data:text/vtt,WEBVTT"
                    srcLang="zh"
                  />
                </video>
              ) : (
                <audio controls src={preview.url}>
                  <track
                    kind="captions"
                    src="data:text/vtt,WEBVTT"
                    srcLang="zh"
                  />
                </audio>
              )}
            </dialog>
          )}
          <div className={styles.promptFooter}>
            <button
              type="button"
              onClick={() => onChange({ ...draft, prompt: example })}
            >
              <BulbOutlined aria-hidden="true" />
              试试示例
            </button>
            {mode === 'VIDEO' ? (
              <label
                className={styles.subtitleConstraint}
                title="勾选后，提交时自动在提示词前加上：视频画面中禁止出现任何形式的字幕"
              >
                <input
                  type="checkbox"
                  checked={draft.suppressSubtitles !== false}
                  onChange={(event) =>
                    onChange({
                      ...draft,
                      suppressSubtitles: event.target.checked,
                    })
                  }
                />
                字幕显示反向约束
              </label>
            ) : null}
            <span className={styles.promptCount}>{draft.prompt.length} 字</span>
          </div>
        </div>
      </div>
      {polishError ? (
        <p role="alert" className={styles.error}>
          {polishError}
        </p>
      ) : null}
      {selected?.configStatus === 'invalid' ? (
        <p role="alert" className={styles.error}>
          模型扩展配置有误，请在管理后台检查。
        </p>
      ) : null}
      {source && (
        <label className={styles.setting}>
          {editing ? '视频编辑' : '视频参考'}
          <DownOutlined aria-hidden="true" />
          <select
            aria-label="视频用途"
            value={editing ? 'edit' : 'reference'}
            onChange={(event) =>
              setParameters({ videoEdit: event.target.value === 'edit' })
            }
          >
            <option value="edit">视频编辑</option>
            <option value="reference">视频参考</option>
          </select>
        </label>
      )}
      {editing ? (
        <span className={styles.setting}>比例和时长跟随原视频</span>
      ) : (
        <label className={styles.setting} title="画面比例">
          <AimOutlined aria-hidden="true" />
          {draft.parameters.aspectRatio || (mode === 'IMAGE' ? '1:1' : '9:16')}
          <DownOutlined aria-hidden="true" />
          <select
            aria-label="画面比例"
            value={draft.parameters.aspectRatio || ''}
            onChange={(event) =>
              setParameters({
                aspectRatio: event.target.value || undefined,
                size: undefined,
              })
            }
          >
            <option value="">默认</option>
            {['1:1', '16:9', '9:16', '3:4', '4:3'].map((value) => (
              <option key={value}>{value}</option>
            ))}
          </select>
        </label>
      )}
      {selected ? (
        <div className={styles.parameters} key={selected.id}>
          {mode === 'VIDEO' && !Object.keys(selected.references).length ? (
            <p className={styles.help}>
              模型未配置参考素材规则，使用文本生成视频。
            </p>
          ) : null}
          {mode === 'IMAGE' ? (
            <>
              {selected.imageOptions ? (
                <>
                  <label className={styles.setting}>
                    分辨率{' '}
                    {draft.parameters.resolution === 'STANDARD'
                      ? '标准'
                      : draft.parameters.resolution ||
                        draft.parameters.size ||
                        '标准'}
                    <DownOutlined aria-hidden="true" />
                    <select
                      aria-label="图片分辨率"
                      value={draft.parameters.resolution || 'STANDARD'}
                      onChange={(e) =>
                        setParameters({
                          resolution: e.target.value,
                          size: undefined,
                        })
                      }
                    >
                      {selected.providerCode !== 'ANTV_IMAGE_4K' && (
                        <>
                          <option value="STANDARD">标准</option>
                          <option value="2K">2K</option>
                        </>
                      )}
                      <option value="4K">4K</option>
                    </select>
                  </label>
                  <label className={styles.setting}>
                    画质{' '}
                    {draft.parameters.quality === 'high'
                      ? '高'
                      : qualityLabels[draft.parameters.quality || 'auto'] ||
                        '自动'}
                    <DownOutlined aria-hidden="true" />
                    <select
                      aria-label="画质"
                      value={draft.parameters.quality || 'auto'}
                      onChange={(e) =>
                        setParameters({ quality: e.target.value })
                      }
                    >
                      <option value="auto">自动</option>
                      <option value="low">低</option>
                      <option value="medium">中</option>
                      <option value="high">高</option>
                      {['xhigh', 'max'].includes(
                        draft.parameters.quality || '',
                      ) && (
                        <option value={draft.parameters.quality}>
                          {qualityLabels[draft.parameters.quality || '']}
                        </option>
                      )}
                    </select>
                  </label>
                </>
              ) : (
                selected.providerCode?.toLowerCase() === 'openai' && (
                  <label className={styles.setting}>
                    {draft.parameters.size || '分辨率'}
                    <DownOutlined aria-hidden="true" />
                    <select
                      aria-label="图片分辨率"
                      value={draft.parameters.size || ''}
                      onChange={(e) =>
                        setParameters({ size: e.target.value || undefined })
                      }
                    >
                      <option value="">默认分辨率</option>
                      {[1, 2].map((scale) => {
                        const [w, h] = (
                          {
                            '16:9': [1280, 720],
                            '9:16': [720, 1280],
                            '3:4': [768, 1024],
                            '4:3': [1024, 768],
                            '2:3': [1024, 1536],
                            '3:2': [1536, 1024],
                          } as Record<string, number[]>
                        )[draft.parameters.aspectRatio || ''] || [1024, 1024];
                        const size = `${w * scale}x${h * scale}`;
                        return (
                          <option key={size} value={size}>
                            {size}
                          </option>
                        );
                      })}
                    </select>
                  </label>
                )
              )}
              <div className={styles.twoColumns}>
                {!selected.imageOptions && (
                  <div className={styles.field}>
                    <div className={styles.fieldLabel}>图片质量</div>
                    <div className={styles.setting} title="图片质量">
                      <TagOutlined aria-hidden="true" />
                      {selected.quality
                        ? qualityLabels[selected.quality] || selected.quality
                        : '模型默认'}
                    </div>
                  </div>
                )}
                <div className={styles.field}>
                  <div className={styles.fieldLabel}>生成数量</div>
                  <label className={styles.setting}>
                    <AppstoreOutlined aria-hidden="true" />
                    {draft.parameters.count ?? 1} 张
                    <DownOutlined aria-hidden="true" />
                    <select
                      aria-label="生成数量"
                      value={draft.parameters.count ?? 1}
                      onChange={(e) =>
                        setParameters({ count: Number(e.target.value) })
                      }
                    >
                      {imageCountOptions(selected).map((value) => (
                        <option key={value} value={value}>
                          {value} 张
                        </option>
                      ))}
                    </select>
                  </label>
                </div>
              </div>
            </>
          ) : (
            <div className={styles.twoColumns}>
              {!editing && (
                <div className={styles.field}>
                  <label
                    className={styles.fieldLabel}
                    htmlFor={`duration-${mode}`}
                  >
                    视频时长
                  </label>
                  {selected.duration ? (
                    <>
                      <div className={styles.numberField}>
                        <input
                          id={`duration-${mode}`}
                          type="number"
                          aria-label="视频时长"
                          min={selected.duration.min}
                          max={selected.duration.max}
                          step={1}
                          disabled={draft.parameters.intelligentDuration}
                          value={
                            draft.parameters.durationSeconds ??
                            selected.duration.min
                          }
                          onChange={(event) =>
                            setParameters({
                              durationSeconds: Number(event.target.value),
                            })
                          }
                        />
                        <span>秒</span>
                      </div>
                      {selected.duration.intelligent ? (
                        <label className={styles.intelligent}>
                          <input
                            type="checkbox"
                            checked={Boolean(
                              draft.parameters.intelligentDuration,
                            )}
                            onChange={(event) =>
                              setParameters({
                                intelligentDuration: event.target.checked,
                              })
                            }
                          />
                          智能时长
                        </label>
                      ) : null}
                    </>
                  ) : (
                    <div className={styles.readonly}>模型默认</div>
                  )}
                </div>
              )}
              <div className={styles.field}>
                <label
                  className={styles.fieldLabel}
                  htmlFor={`resolution-${mode}`}
                >
                  分辨率
                </label>
                {selected.resolutions.length ? (
                  <select
                    id={`resolution-${mode}`}
                    aria-label="分辨率"
                    value={draft.parameters.resolution || ''}
                    onChange={(event) =>
                      setParameters({ resolution: event.target.value })
                    }
                  >
                    {selected.resolutions.map((value) => (
                      <option key={value} value={value}>
                        {value.toUpperCase()}
                      </option>
                    ))}
                  </select>
                ) : (
                  <div className={styles.readonly}>模型默认</div>
                )}
              </div>
            </div>
          )}
          <details className={styles.advanced}>
            <summary>模型配置说明</summary>
            <p>参数来自管理后台，未配置的选项使用模型默认值。</p>
            {selected.providerName ? (
              <p>模型服务商：{selected.providerName}</p>
            ) : null}
            {selected.outputFormat ? (
              <p>输出格式：{selected.outputFormat.toUpperCase()}</p>
            ) : null}
            <p>参考素材完成校验后提交；生成前会确认本次预计消耗积分。</p>
          </details>
        </div>
      ) : (
        <>
          <span className={styles.setting} aria-disabled="true">
            分辨率 <DownOutlined />
          </span>
          {mode === 'IMAGE' ? (
            <>
              <span className={styles.setting} aria-disabled="true">
                <TagOutlined />
                质量
              </span>
              <span className={styles.setting} aria-disabled="true">
                <AppstoreOutlined />1 张
              </span>
            </>
          ) : (
            <span className={styles.setting} aria-disabled="true">
              时长
            </span>
          )}
        </>
      )}
    </fieldset>
  );
}
