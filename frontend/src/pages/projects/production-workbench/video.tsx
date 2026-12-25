import { useLocation, useOutletContext, useParams } from '@umijs/max';
import type { Project } from '@/services/account-team/types';
import VideoWorkbench from './video-workbench';

const ProductionWorkbenchVideo = () => {
  const params = useParams<{ id: string }>();
  const { project } = useOutletContext<{ project?: Project }>();
  const projectId = Number(params.id);
  const query = new URLSearchParams(useLocation().search);
  const episode = Number(query.get('episodeNo'));
  const playEpisode =
    query.get('play') === '1' && Number.isSafeInteger(episode) && episode > 0
      ? episode
      : undefined;
  return (
    <VideoWorkbench
      key={`${projectId}:${playEpisode}`}
      playEpisode={playEpisode}
      projectId={projectId}
      canEdit={project?.capabilities?.canEdit}
    />
  );
};

export default ProductionWorkbenchVideo;
