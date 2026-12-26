import { useEffect, useRef, useState } from 'react';
import { Button, Card, Empty, Input, Modal, Space, Tag, message } from 'antd';
import { PlusOutlined, UploadOutlined } from '@ant-design/icons';
import { createProduct, createProductSku, queryProductLibrary, uploadProductView, type ProductRecord, type ProductSku, type ProductView } from './service';
import styles from './index.module.css';

const labels = { FRONT: '正视图', SIDE: '侧视图', BACK: '背视图' } as const;
export default function ProductLibraryPage() {
  const [products, setProducts] = useState<ProductRecord[]>([]); const [selected, setSelected] = useState<ProductRecord>();
  const [productOpen, setProductOpen] = useState(false); const [skuOpen, setSkuOpen] = useState(false);
  const [name, setName] = useState(''); const [skuCode, setSkuCode] = useState(''); const [skuName, setSkuName] = useState('');
  const input = useRef<HTMLInputElement>(null); const [target, setTarget] = useState<{ sku: ProductSku; view: ProductView['viewType'] }>();
  const reload = async (id?: number) => { const result = await queryProductLibrary(); const rows = result.data ?? []; setProducts(rows); setSelected(rows.find(x => x.id === id) ?? rows[0]); };
  useEffect(() => { void reload(); }, []);
  return <main className={styles.page}>
    <header className={styles.header}><div><span>PRODUCT LIBRARY</span><h1>产品库</h1><p>主款、衍生 SKU 和三视图统一管理，产品素材与项目资产隔离存储。</p></div><Button type="primary" icon={<PlusOutlined />} onClick={() => setProductOpen(true)}>新增主款</Button></header>
    <div className={styles.layout}><aside className={styles.list}><strong>产品主款 {products.length}</strong>{products.map(p => <button key={p.id} className={selected?.id === p.id ? styles.active : ''} onClick={() => setSelected(p)}>{p.name}<small>{p.skus.length} 个 SKU</small></button>)}{!products.length && <Empty description="暂无产品" />}</aside>
      <section className={styles.detail}>{selected ? <><div className={styles.detailHead}><div><h2>{selected.name}</h2><p>{selected.description || '可用于爆款复刻的产品版本'}</p></div><Button icon={<PlusOutlined />} onClick={() => setSkuOpen(true)}>新增 SKU</Button></div><div className={styles.grid}>{selected.skus.map(sku => <Card key={sku.id} title={<Space>{sku.name}<Tag>{sku.skuCode}</Tag></Space>} extra={`版本 ${sku.version}`}><div className={styles.views}>{(['FRONT','SIDE','BACK'] as const).map(view => { const item = sku.views.find(x => x.viewType === view); return <div key={view}>{item?.imageUrl ? <img src={item.imageUrl} alt={labels[view]} /> : <button onClick={() => { setTarget({ sku, view }); input.current?.click(); }}><UploadOutlined />上传{labels[view]}</button>}<small>{labels[view]}</small></div>; })}</div></Card>)}</div></> : <Empty description="选择产品主款" />}</section></div>
    <input ref={input} hidden type="file" accept="image/*" onChange={async e => { const file = e.target.files?.[0]; if (!file || !target || !selected) return; try { await uploadProductView(selected.id, target.sku.id, target.view, file); message.success('上传成功'); await reload(selected.id); } catch { message.error('上传失败'); } e.currentTarget.value = ''; }} />
    <Modal open={productOpen} title="新增主款" onCancel={() => setProductOpen(false)} onOk={async () => { if (!name.trim()) return; await createProduct({ name }); setName(''); setProductOpen(false); await reload(); }}><Input placeholder="产品名称" value={name} onChange={e => setName(e.target.value)} /></Modal>
    <Modal open={skuOpen} title="新增 SKU" onCancel={() => setSkuOpen(false)} onOk={async () => { if (!selected || !skuCode.trim() || !skuName.trim()) return; await createProductSku(selected.id, { skuCode, name: skuName }); setSkuCode(''); setSkuName(''); setSkuOpen(false); await reload(selected.id); }}><Input placeholder="SKU 编码" value={skuCode} onChange={e => setSkuCode(e.target.value)} /><Input placeholder="SKU 名称" value={skuName} onChange={e => setSkuName(e.target.value)} /></Modal>
  </main>;
}
