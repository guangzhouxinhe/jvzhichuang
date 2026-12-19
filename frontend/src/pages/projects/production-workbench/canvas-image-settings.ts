import { queryAiImageResults, queryAiImageTask, type VisualVariant } from './service';
import type { ProjectModelOption } from './ai-config/service';

// Resolve the selected result, not the newest task (it can be failed or a different version).
export async function selectedImageSettings(projectId: number, variant: VisualVariant, models: ProjectModelOption[], currentRequest: () => boolean) {
  if (!variant.currentImageResultId) return;
  for (let current = 1; currentRequest(); current++) {
    const { data: page } = await queryAiImageResults(projectId, {
      targetType: 'VISUAL_VARIANT', targetId: variant.id, current, pageSize: 50,
    });
    const image = page.data.find(item => item.id === variant.currentImageResultId);
    if (image?.taskId && currentRequest()) {
      const { data: task } = await queryAiImageTask(projectId, image.taskId);
      if (!task || task.targetType !== 'VISUAL_VARIANT' || task.targetId !== variant.id) return;
      const previousImages = (task.referenceImages ?? []).flatMap(url => {
        const match = url.match(/^\/api\/projects\/(\d+)\/ai-image-results\/(\d+)\/download$/);
        return match && Number(match[1]) === projectId ? [Number(match[2])] : [];
      });
      return {
        previousImages,
        values: {
          ...(task.prompt ? { prompt: task.prompt } : {}),
          ...(task.negativePrompt != null ? { negativePrompt: task.negativePrompt } : {}),
          ...(models.some(model => model.id === task.modelId) ? { modelId: task.modelId } : {}),
          ...([1, 2, 4].includes(task.imageCount) ? { imageCount: task.imageCount } : {}),
          ...(task.aspectRatio ? { aspectRatio: task.aspectRatio } : {}),
        },
      };
    }
    if (image || !page.data.length || current * page.pageSize >= page.total) return;
  }
  return undefined;
}
