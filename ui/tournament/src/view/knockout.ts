import type { VNode } from 'snabbdom';

import { hl } from 'lib/view';

import type TournamentController from '../ctrl';
import {
  knockoutFromServer,
  knockoutPlacements,
  matchWinner,
  resolvePlayer,
  type KnockoutBracket,
  type KnockoutMatch,
  type KnockoutPlayer,
  type KnockoutResults,
  type KnockoutSide,
} from '../knockout/bracket';

export type KnockoutResultHandler = (matchId: string, side: KnockoutSide) => void;

const avatar = (player: KnockoutPlayer) =>
  player.flair
    ? hl('img.kb-avatar', {
        attrs: { src: site.asset.flairSrc(player.flair), alt: '', loading: 'lazy' },
      })
    : hl(
        'span.kb-avatar.kb-avatar--initials',
        player.title ? `${player.title} ${player.name.slice(0, 1)}` : player.name.slice(0, 1),
      );

const playerRow = (
  bracket: KnockoutBracket,
  match: KnockoutMatch,
  side: KnockoutSide,
  results: KnockoutResults,
  onResult?: KnockoutResultHandler,
): VNode => {
  const ref = side === 'a' ? match.a : match.b;
  const player = resolvePlayer(bracket, ref, results);
  const isWinner = matchWinner(match, results) === side;
  const isBye = ref.kind === 'bye';
  const clickable = !!player && !isBye && !!onResult;

  return hl(
    'div.kb-row',
    {
      class: {
        'kb-row--winner': isWinner,
        'kb-row--bye': isBye,
        'kb-row--clickable': clickable,
      },
      on: clickable && onResult ? { click: () => onResult(match.id, side) } : undefined,
    },
    player
      ? [avatar(player), hl('span.kb-name', player.name)]
      : [hl('span.kb-avatar.kb-avatar--empty'), hl('span.kb-name', isBye ? '—' : 'Ожидает')],
  );
};

const stalemateNote = (
  bracket: KnockoutBracket,
  match: KnockoutMatch,
  results: KnockoutResults,
): string | undefined => {
  const outcome = results[match.id];
  if (outcome?.kind !== 'stalemate') return undefined;
  const blitz = outcome.blitz;
  if (!blitz) return 'Пат — блиц 1 мин. каждому';
  if (blitz.result === 'stalemate') return 'Блиц тоже пат — победа чёрным';
  if (blitz.result === undefined) {
    const black = resolvePlayer(bracket, blitz.blackSide === 'a' ? match.a : match.b, results);
    return `Блиц 1 мин. каждому, чёрные — ${black?.name ?? '?'}`;
  }
  return undefined;
};

/** Series score of a pair: only shown when the pair is played as a series of games. */
const seriesScore = (match: KnockoutMatch): VNode | undefined =>
  match.bestOf > 1 && match.wins[0] + match.wins[1] > 0
    ? hl(
        'div.kb-score',
        { attrs: { title: `Серия до ${Math.ceil(match.bestOf / 2)} побед` } },
        `${match.wins[0]} : ${match.wins[1]}`,
      )
    : undefined;

const matchCard = (
  bracket: KnockoutBracket,
  match: KnockoutMatch,
  results: KnockoutResults,
  onResult?: KnockoutResultHandler,
): VNode => {
  const note = stalemateNote(bracket, match, results);
  return hl(
    'div.kb-match',
    { class: { 'kb-match--done': !!matchWinner(match, results), 'kb-match--series': match.bestOf > 1 } },
    [
      playerRow(bracket, match, 'a', results, onResult),
      playerRow(bracket, match, 'b', results, onResult),
      seriesScore(match),
      note ? hl('div.kb-note', note) : undefined,
      match.places ? hl('div.kb-places', `${match.places[0]}–${match.places[1]} место`) : undefined,
    ],
  );
};

/** Round name from the end of a group: the last round is always its final. */
const roundTitle = (round: number, rounds: number[], main: boolean): string => {
  const fromEnd = rounds.length - rounds.indexOf(round);
  if (!main) return rounds.length > 1 ? `Круг ${round}` : '';
  if (fromEnd === 1) return 'Финал';
  if (fromEnd === 2) return 'Полуфинал';
  return `1/${2 ** (fromEnd - 1)} финала`;
};

const groupView = (
  bracket: KnockoutBracket,
  group: string,
  label: string,
  results: KnockoutResults,
  onResult?: KnockoutResultHandler,
): VNode => {
  const matches = bracket.matches.filter(m => m.group === group);
  const rounds = [...new Set(matches.map(m => m.round))].sort((x, y) => x - y);
  return hl('section.kb-group', [
    hl('h3.kb-group__title', label),
    hl(
      'div.kb-rounds',
      rounds.map(round => {
        const title = roundTitle(round, rounds, group === 'main');
        return hl('div.kb-round', [
          title && hl('div.kb-round__title', title),
          ...matches.filter(m => m.round === round).map(m => matchCard(bracket, m, results, onResult)),
        ]);
      }),
    ),
  ]);
};

const standingsView = (bracket: KnockoutBracket, results: KnockoutResults): VNode | undefined => {
  const placements = knockoutPlacements(bracket, results);
  if (placements.size === 0) return undefined;
  return hl(
    'ol.kb-standings',
    [...placements.entries()]
      .sort(([x], [y]) => x - y)
      .map(([place, player]) =>
        hl('li.kb-standing', [
          hl('span.kb-place', `${place}`),
          avatar(player),
          hl('span.kb-name', player.name),
        ]),
      ),
  );
};

const championView = (bracket: KnockoutBracket, results: KnockoutResults): VNode | undefined => {
  const champion = knockoutPlacements(bracket, results).get(1);
  if (!champion) return undefined;
  return hl('div.kb-champion', [
    avatar(champion),
    hl('span.kb-champion__name', champion.name),
    hl('span.kb-champion__label', 'Победитель'),
  ]);
};

/** Renders a knockout bracket. Styling lives in css/_knockout.scss, colours are CSS variables there. */
export const knockoutBracketView = (
  bracket: KnockoutBracket,
  results: KnockoutResults = {},
  onResult?: KnockoutResultHandler,
): VNode => {
  const groups: { group: string; label: string }[] = [];
  for (const m of bracket.matches) {
    if (!groups.some(g => g.group === m.group)) groups.push({ group: m.group, label: m.label });
  }
  return hl('div.knockout-bracket', [
    championView(bracket, results),
    ...groups.map(g => groupView(bracket, g.group, g.label, results, onResult)),
    standingsView(bracket, results),
  ]);
};

/** Bracket section of the tournament page, built from the server JSON. */
export const knockoutSection = (ctrl: TournamentController): VNode | undefined => {
  const data = ctrl.data.knockout;
  if (!data) return undefined;
  const { results, ...bracket } = knockoutFromServer(data);
  const bestOf = bracket.matches[0]?.bestOf ?? 1;
  const title = bestOf > 1 ? `Сетка на выбывание · до ${Math.ceil(bestOf / 2)} побед` : 'Сетка на выбывание';
  return hl('section.kb-section', [hl('h2.kb-section__title', title), knockoutBracketView(bracket, results)]);
};
