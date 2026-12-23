import { UploadOutlined } from '@ant-design/icons';
import { App, AutoComplete, Input, Modal } from 'antd';
import { useEffect, useState } from 'react';
import type { PublicStyle } from '@/pages/style-library/service';
import styles from './index.module.css';
import { type Rules, saveStyle } from './service';

const labels = {
  common: '通用提示词',
  character: '角色提示词',
  scene: '场景提示词',
  prop: '道具提示词',
};
const fields = Object.keys(labels) as (keyof Rules)[];
export default function StyleEditor({
  item,
  categories,
  category,
  onCancel,
  onSaved,
}: {
  item?: PublicStyle & Rules;
  categories: string[];
  category: string;
  onCancel: () => void;
  onSaved: (style: PublicStyle) => void;
}) {
  const { message } = App.useApp();
  const [values, setValues] = useState({
    name: item?.name || '',
    category: item?.category || (category === '全部' ? '' : category),
    description: item?.description || '',
    common: item?.common || '',
    character: item?.character || '',
    scene: item?.scene || '',
    prop: item?.prop || '',
  });
  const [file, setFile] = useState<File>();
  const [preview, setPreview] = useState(item?.imageUrl);
  const [busy, setBusy] = useState(false);
  useEffect(() => {
    if (!file) return;
    const url = URL.createObjectURL(file);
    setPreview(url);
    return () => URL.revokeObjectURL(url);
  }, [file]);
  function choose(next?: File) {
    if (!next) return;
    if (
      !['image/png', 'image/jpeg', 'image/webp'].includes(next.type) ||
      next.size > 10 * 1024 * 1024
    )
      return void message.warning('请选择 10 MB 以内的 JPG、PNG 或 WebP 图片');
    setFile(next);
  }
  async function submit() {
    if (busy) return;
    if (!item && !file) return void message.warning('请上传风格海报');
    if (
      !values.name.trim() ||
      !values.category.trim() ||
      values.category.trim() === '全部' ||
      fields.some((k) => !values[k].trim())
    )
      return void message.warning('请填写风格名称、有效分类和四段提示词');
    const data = new FormData();
    for (const [k, v] of Object.entries(values)) data.append(k, v.trim());
    if (item) data.append('previous', item.externalId);
    if (file) data.append('poster', file);
    setBusy(true);
    try {
      const result = await saveStyle(data);
      if (!result.success)
        return void message.error(result.errorMessage || '保存失败');
      onSaved(result.data);
    } catch {
      message.error('保存失败，已保留填写内容');
    } finally {
      setBusy(false);
    }
  }
  return (
    <Modal
      open
      centered
      width={920}
      title={item ? '修改风格' : '新增风格'}
      onOk={submit}
      okText="保存风格"
      cancelText="取消"
      confirmLoading={busy}
      onCancel={() => {
        if (!busy) onCancel();
      }}
      styles={{ body: { maxHeight: '72vh', overflowY: 'auto' } }}
    >
      <div className={styles.editor}>
        <div>
          <label
            className={styles.poster}
            onDragOver={(e) => e.preventDefault()}
            onDrop={(e) => {
              e.preventDefault();
              choose(e.dataTransfer.files[0]);
            }}
          >
            {preview && <img alt="风格海报" src={preview} />}
            <span>
              <UploadOutlined /> {preview ? '更换海报' : '上传风格海报'}
            </span>
            <input
              type="file"
              aria-label="风格海报"
              accept="image/png,image/jpeg,image/webp"
              onChange={(e) => choose(e.target.files?.[0])}
            />
          </label>
          <label htmlFor="style-name">
            风格名称
            <Input
              id="style-name"
              maxLength={120}
              value={values.name}
              onChange={(e) => setValues({ ...values, name: e.target.value })}
            />
          </label>
          <label htmlFor="style-category">
            风格分类
            <AutoComplete
              id="style-category"
              style={{ width: '100%' }}
              value={values.category}
              maxLength={64}
              placeholder="选择或输入新分类"
              options={categories
                .filter((c) => c.includes(values.category))
                .map((value) => ({ value }))}
              onChange={(category) => setValues({ ...values, category })}
            />
          </label>
          <label htmlFor="style-description">
            风格简介（选填）
            <Input.TextArea
              id="style-description"
              rows={4}
              maxLength={2000}
              value={values.description}
              onChange={(e) =>
                setValues({ ...values, description: e.target.value })
              }
            />
          </label>
        </div>
        <div>
          {fields.map((field) => (
            <label key={field} htmlFor={`style-${field}`}>
              {labels[field]}
              <Input.TextArea
                id={`style-${field}`}
                rows={4}
                maxLength={3000}
                value={values[field]}
                onChange={(e) =>
                  setValues({ ...values, [field]: e.target.value })
                }
              />
            </label>
          ))}
        </div>
      </div>
    </Modal>
  );
}
