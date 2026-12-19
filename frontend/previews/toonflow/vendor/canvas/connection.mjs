// Toonflow-app 4c38a988, packages/nodeScaffold/src/connection.ts (MIT).
function getDataTypes(dataType) {
  const types = Array.isArray(dataType) ? dataType : [dataType];
  return types.every(type => typeof type === 'string')
    ? types.flatMap(type => type.split(',')).map(type => type.trim()).filter(Boolean)
    : [];
}

export function isTypeCompatible(sourceType, targetType) {
  const sourceTypes = getDataTypes(sourceType);
  const targetTypes = getDataTypes(targetType);
  return sourceTypes.length > 0 && targetTypes.length > 0
    && (sourceTypes.includes('*') || targetTypes.includes('*') || sourceTypes.some(type => targetTypes.includes(type)));
}

export function validateConnection(connection, context) {
  if (connection.source === connection.target) return false;
  const { sourceNode, targetNode } = context;
  const sourceHandles = Array.isArray(sourceNode?.data.handles) ? sourceNode.data.handles : [];
  const targetHandles = Array.isArray(targetNode?.data.handles) ? targetNode.data.handles : [];
  const source = sourceHandles.find(item => item?.id === connection.sourceHandle && item.type === 'source');
  const target = targetHandles.find(item => item?.id === connection.targetHandle && item.type === 'target');
  if (!source || !target || !isTypeCompatible(source.dataType, target.dataType)) return false;
  try {
    return !targetNode.isValidTargetPos || targetNode.isValidTargetPos(connection, context) === true;
  } catch (error) {
    console.error('节点连接校验失败', error);
    return false;
  }
}

// From apps/web/src/pages/workspace/panels/canvas/index.vue.
export const defaultEdgeOptions = {
  type: 'simplebezier', animated: false, focusable: false, selectable: false, updatable: false,
  interactionWidth: 40,
  class: ({ sourceNode, targetNode, data }) => {
    const active = sourceNode.selected || sourceNode.dragging || targetNode.selected || targetNode.dragging;
    return `${data?.relation ? `toon-${data.relation}` : ''}${active ? ' edgeNodeActive edgeActive animated' : ''}`;
  },
};
