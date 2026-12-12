export interface Board {
  id: number;
  prompt: string;
  duration: number;
}

export interface Candidate {
  id: number;
  source: string;
  sourceDuration: number;
  duration: number;
  prompt: string;
  mode: string;
}

export function makeCandidate(
  board: Board,
  mode: string,
  target: number,
): Candidate;

export function applyCandidate<T extends Board>(
  board: T,
  candidate: Candidate,
  sync: boolean,
): { previous: T; board: Omit<T, 'prompt' | 'duration'> & Board };
