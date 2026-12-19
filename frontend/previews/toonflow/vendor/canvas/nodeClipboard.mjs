// Adapted from Toonflow-app apps/web/src/pages/workspace/panels/canvas/nodeClipboard.ts (MIT).
const nodeClipboardCommand = /^toonflow:paste-node:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;

async function openClipboardDatabase() {
  return new Promise((resolve, reject) => {
    const request = indexedDB.open('antv.toonflow.nodeClipboard', 1);
    request.onupgradeneeded = () => request.result.createObjectStore('nodes');
    request.onsuccess = () => resolve(request.result);
    request.onerror = () => reject(request.error);
  });
}

async function accessClipboard(entry) {
  const database = await openClipboardDatabase();
  try {
    return await new Promise((resolve, reject) => {
      const transaction = database.transaction('nodes', entry ? 'readwrite' : 'readonly');
      const store = transaction.objectStore('nodes');
      const request = entry ? store.put(entry, 'latest') : store.get('latest');
      transaction.oncomplete = () => resolve(entry ?? request.result);
      transaction.onabort = () => reject(transaction.error ?? new Error('节点剪贴数据读写失败'));
    });
  } finally { database.close(); }
}

export async function writeClipboardNodes(snapshot, scope) {
  const command = `toonflow:paste-node:${crypto.randomUUID()}`;
  await accessClipboard({ command, scope, ...snapshot });
  await navigator.clipboard.writeText(command);
}

export async function readClipboardNodes(command, scope, isAllowed) {
  if (!nodeClipboardCommand.test(command)) return;
  const entry = await accessClipboard();
  if (!entry || entry.command !== command) throw new Error('节点剪贴数据已失效，请重新复制');
  if (entry.scope !== scope) throw new Error('复制的节点只可粘贴到同一分集画布');
  const { nodes, edges } = entry;
  if (!Array.isArray(nodes) || !nodes.length || !Array.isArray(edges) || nodes.some(node => !isAllowed(node))) {
    throw new Error('节点剪贴数据格式错误，请重新复制');
  }
  const ids = new Set(nodes.map(node => node.id));
  if (ids.size !== nodes.length || edges.some(edge => !edge || !ids.has(edge.source) || !ids.has(edge.target))) {
    throw new Error('节点剪贴数据格式错误，请重新复制');
  }
  return { nodes, edges };
}
