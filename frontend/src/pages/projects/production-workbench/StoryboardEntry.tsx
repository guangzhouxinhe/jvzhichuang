import { useLocation, useParams } from '@umijs/max';
import EpisodeOverview from './EpisodeOverview';
import Storyboard from './storyboard';
import { readStoryboardTarget } from './video-workbench-state';

export default function StoryboardEntry() {
  const { id } = useParams<{ id: string }>();
  const target = readStoryboardTarget(useLocation().search);
  return target.episodeNo ? (
    <Storyboard />
  ) : (
    <EpisodeOverview key={id} projectId={Number(id)} />
  );
}
