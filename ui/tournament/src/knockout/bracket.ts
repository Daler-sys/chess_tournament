export interface KnockoutPlayer {
  id: string;
  name: string;
  title?: string;
  flair?: string;
}

export type KnockoutRef =
  | { kind: 'player'; id: string }
  | { kind: 'bye' }
  | { kind: 'winner'; match: string }
  | { kind: 'loser'; match: string };

export type KnockoutSide = 'a' | 'b';

export interface KnockoutMatch {
  id: string;
  group: string;
  label: string;
  round: number;
  a: KnockoutRef;
  b: KnockoutRef;
  /** Games in the pair: the first side to win the majority takes it. 1 = a single game. */
  bestOf: number;
  /** Games won by the a side and the b side. */
  wins: [number, number];
  /** Places awarded to the winner and the loser; set only on the final match of a group. */
  places?: [number, number];
}

export interface KnockoutPlace {
  place: number;
  ref: KnockoutRef;
}

export interface KnockoutBracket {
  players: KnockoutPlayer[];
  matches: KnockoutMatch[];
  singles: KnockoutPlace[];
}

/** Blitz after a stalemate: 1 minute each. If it also ends in stalemate, black wins. */
export interface KnockoutBlitz {
  /** Random at blitz start; the side that plays black. */
  blackSide: KnockoutSide;
  /** Winner side, or 'stalemate' (black wins). Undefined while the blitz is still running. */
  result?: KnockoutSide | 'stalemate';
}

export type KnockoutOutcome =
  | { kind: 'win'; side: KnockoutSide }
  | { kind: 'stalemate'; blitz?: KnockoutBlitz };

export type KnockoutResults = Record<string, KnockoutOutcome>;

const BYE: KnockoutRef = { kind: 'bye' };

const nextPowerOfTwo = (n: number): number => {
  let size = 1;
  while (size < n) size *= 2;
  return size;
};

/** Standard seeding order: 1 vs last, 2 vs second last, ... Returns 1-based seeds. */
const seedOrder = (size: number): number[] =>
  size === 1 ? [1] : seedOrder(size / 2).flatMap(seed => [seed, size + 1 - seed]);

const isBye = (match: KnockoutMatch) => match.a.kind === 'bye' || match.b.kind === 'bye';

const buildGroup = (
  refs: KnockoutRef[],
  base: number,
  group: string,
  label: string,
  matches: KnockoutMatch[],
  singles: KnockoutPlace[],
): void => {
  if (refs.length === 0) return;
  if (refs.length === 1) {
    singles.push({ place: base, ref: refs[0] });
    return;
  }

  const order = seedOrder(nextPowerOfTwo(refs.length));
  let entrants = order.map(seed => (seed <= refs.length ? refs[seed - 1] : BYE));

  for (let round = 1; entrants.length > 1; round++) {
    const roundMatches: KnockoutMatch[] = [];
    const winners: KnockoutRef[] = [];

    for (let i = 0; i < entrants.length; i += 2) {
      const match: KnockoutMatch = {
        id: `${group}-r${round}-m${i / 2 + 1}`,
        group,
        label,
        round,
        a: entrants[i],
        b: entrants[i + 1],
        bestOf: 1,
        wins: [0, 0],
      };
      roundMatches.push(match);
      matches.push(match);
      winners.push({ kind: 'winner', match: match.id });
    }

    if (winners.length === 1) {
      roundMatches[0].places = [base, base + 1];
    } else {
      const losers: KnockoutRef[] = roundMatches
        .filter(m => !isBye(m))
        .map(m => ({ kind: 'loser', match: m.id }));
      const subBase = base + roundMatches.length;
      const subLabel = `Места ${subBase}–${subBase + losers.length - 1}`;
      buildGroup(losers, subBase, `${group}.${round}`, subLabel, matches, singles);
    }

    entrants = winners;
  }
};

export const buildKnockout = (players: KnockoutPlayer[]): KnockoutBracket => {
  const matches: KnockoutMatch[] = [];
  const singles: KnockoutPlace[] = [];
  const refs: KnockoutRef[] = players.map(player => ({ kind: 'player', id: player.id }));
  buildGroup(refs, 1, 'main', 'Основная сетка', matches, singles);
  return { players, matches, singles };
};

/** Data stored by the server in the tournament JSON. */
export interface KnockoutServerRef {
  kind: 'player' | 'bye' | 'winner' | 'loser';
  id?: string;
  match?: string;
}

export interface KnockoutServerData {
  players: KnockoutPlayer[];
  matches: {
    id: string;
    group: string;
    label: string;
    round: number;
    a: KnockoutServerRef;
    b: KnockoutServerRef;
    bestOf?: number;
    wins?: [number, number];
    places?: [number, number];
  }[];
  singles: { place: number; ref: KnockoutServerRef }[];
  results: KnockoutResults;
}

const fromServerRef = (ref: KnockoutServerRef): KnockoutRef => {
  if (ref.kind === 'player' && ref.id) return { kind: 'player', id: ref.id };
  if (ref.kind === 'winner' && ref.match) return { kind: 'winner', match: ref.match };
  if (ref.kind === 'loser' && ref.match) return { kind: 'loser', match: ref.match };
  return BYE;
};

/** Converts the server payload into the same shape the bracket builder produces. */
export const knockoutFromServer = (
  data: KnockoutServerData,
): KnockoutBracket & {
  results: KnockoutResults;
} => ({
  players: data.players,
  matches: data.matches.map(m => ({
    id: m.id,
    group: m.group,
    label: m.label,
    round: m.round,
    a: fromServerRef(m.a),
    b: fromServerRef(m.b),
    bestOf: m.bestOf ?? 1,
    wins: m.wins ?? [0, 0],
    places: m.places,
  })),
  singles: data.singles.map(s => ({ place: s.place, ref: fromServerRef(s.ref) })),
  results: data.results,
});

const matchById = (bracket: KnockoutBracket) => new Map(bracket.matches.map(m => [m.id, m]));
const playerById = (bracket: KnockoutBracket) => new Map(bracket.players.map(p => [p.id, p]));

const opposite = (side: KnockoutSide): KnockoutSide => (side === 'a' ? 'b' : 'a');

/** Which side advances. A bye always loses, so the other side wins without a result. */
export const matchWinner = (match: KnockoutMatch, results: KnockoutResults): KnockoutSide | undefined => {
  if (match.a.kind === 'bye') return 'b';
  if (match.b.kind === 'bye') return 'a';
  const outcome = results[match.id];
  if (!outcome) return undefined;
  if (outcome.kind === 'win') return outcome.side;
  const blitz = outcome.blitz;
  if (!blitz || blitz.result === undefined) return undefined;
  return blitz.result === 'stalemate' ? blitz.blackSide : blitz.result;
};

/** Random colour for the blitz game after a stalemate. */
export const drawBlitzBlack = (random: () => number = Math.random): KnockoutSide =>
  random() < 0.5 ? 'a' : 'b';

const resolveRef = (
  ref: KnockoutRef,
  byMatch: Map<string, KnockoutMatch>,
  byPlayer: Map<string, KnockoutPlayer>,
  results: KnockoutResults,
): KnockoutPlayer | undefined => {
  if (ref.kind === 'player') return byPlayer.get(ref.id);
  if (ref.kind === 'bye') return undefined;
  const match = byMatch.get(ref.match);
  if (!match) return undefined;
  const winner = matchWinner(match, results);
  if (!winner) return undefined;
  const side = ref.kind === 'winner' ? winner : opposite(winner);
  return resolveRef(side === 'a' ? match.a : match.b, byMatch, byPlayer, results);
};

export const resolvePlayer = (bracket: KnockoutBracket, ref: KnockoutRef, results: KnockoutResults) =>
  resolveRef(ref, matchById(bracket), playerById(bracket), results);

/** Final places (1 = winner) for every player whose place is already decided. */
export const knockoutPlacements = (
  bracket: KnockoutBracket,
  results: KnockoutResults,
): Map<number, KnockoutPlayer> => {
  const byMatch = matchById(bracket);
  const byPlayer = playerById(bracket);
  const out = new Map<number, KnockoutPlayer>();

  for (const match of bracket.matches) {
    if (!match.places) continue;
    const winner = matchWinner(match, results);
    if (!winner) continue;
    const [winPlace, losePlace] = match.places;
    const winRef = winner === 'a' ? match.a : match.b;
    const loseRef = winner === 'a' ? match.b : match.a;
    const winPlayer = resolveRef(winRef, byMatch, byPlayer, results);
    const losePlayer = resolveRef(loseRef, byMatch, byPlayer, results);
    if (winPlayer) out.set(winPlace, winPlayer);
    if (losePlayer) out.set(losePlace, losePlayer);
  }

  for (const single of bracket.singles) {
    const player = resolveRef(single.ref, byMatch, byPlayer, results);
    if (player) out.set(single.place, player);
  }

  return out;
};
