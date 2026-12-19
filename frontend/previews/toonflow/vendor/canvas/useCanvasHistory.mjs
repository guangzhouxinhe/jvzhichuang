import { computed, ref, shallowRef } from 'vue';

// From Toonflow useCanvasHistory: bounded snapshots, cursor, branch on edit,
// and a single transaction for a group of changes. Storage is owned by the episode.
export function useCanvasHistory(capture, restore) {
  const snapshots = shallowRef([]);
  const cursor = ref(-1);
  const applying = ref(false);
  const grouping = ref(0);
  const canUndo = computed(() => !applying.value && !grouping.value && cursor.value > 0);
  const canRedo = computed(() => !applying.value && !grouping.value && cursor.value < snapshots.value.length - 1);
  function commit() {
    if (applying.value || grouping.value) return;
    const snapshot = JSON.stringify(capture());
    if (snapshot === snapshots.value[cursor.value]) return;
    snapshots.value = [...snapshots.value.slice(0, cursor.value + 1), snapshot].slice(-101);
    cursor.value = snapshots.value.length - 1;
  }
  function begin() { commit(); grouping.value++; }
  function end() { if (grouping.value) grouping.value--; commit(); }
  function move(delta) {
    commit();
    if (!(delta < 0 ? canUndo.value : canRedo.value)) return;
    const next = cursor.value + delta;
    applying.value = true;
    try { restore(JSON.parse(snapshots.value[next])); cursor.value = next; }
    finally { applying.value = false; }
  }
  function reset() { snapshots.value = []; cursor.value = -1; commit(); }
  return { canUndo, canRedo, commit, begin, end, reset, undo: () => move(-1), redo: () => move(1) };
}
