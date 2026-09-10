import type { BracketMatch, Player, PointsMatch, StandingEntry } from './types'

// ── IDs ──────────────────────────────────────────────────
let _pid = 0
let _mid = 0
export const newPlayerId = () => `p${_pid++}`
export const newMatchId = (prefix: string) => `${prefix}${_mid++}`

// ── MATH ─────────────────────────────────────────────────
export function nextPow2(n: number): number {
  let p = 1
  while (p < n) p <<= 1
  return p
}

export function shuffle<T>(arr: T[]): T[] {
  const a = [...arr]
  for (let i = a.length - 1; i > 0; i--) {
    const j = Math.floor(Math.random() * (i + 1));
    [a[i], a[j]] = [a[j], a[i]]
  }
  return a
}

// ── FORMATTING ────────────────────────────────────────────
export function formatDuration(secs: number | null): string {
  if (!secs || secs <= 0) return '—'
  const m = Math.floor(secs / 60)
  const s = secs % 60
  return `${m}:${String(s).padStart(2, '0')}`
}

// ── BRACKET ──────────────────────────────────────────────

/**
 * Distribute byes across slots so no match is bye vs bye.
 * Byes are placed at odd positions from the back of the slot array.
 */
export function arrangeSlots(players: Player[]): (Player | null)[] {
  const M = nextPow2(players.length)
  const B = M - players.length
  const shuffled = shuffle(players)
  const slots: (Player | null | '__bye__')[] = new Array(M).fill(null)

  let byesFilled = 0
  for (let i = M / 2 - 1; i >= 0 && byesFilled < B; i--) {
    slots[2 * i + 1] = '__bye__'
    byesFilled++
  }

  let pi = 0
  for (let i = 0; i < M; i++) {
    if (slots[i] === null) slots[i] = shuffled[pi++]
  }

  return slots.map(s => (s === '__bye__' ? null : (s as Player | null)))
}

export function generateBracket(players: Player[]): BracketMatch[][] {
  const slots = arrangeSlots(players)
  const M = slots.length

  const round1: BracketMatch[] = []
  for (let i = 0; i < M / 2; i++) {
    const p1 = slots[2 * i]
    const p2 = slots[2 * i + 1]
    const bye = p2 === null
    round1.push({
      id: newMatchId('b'),
      p1Id: p1?.id ?? null,
      p2Id: p2?.id ?? null,
      result: bye
        ? { winner: p1!.id, game: 'chess', duration: null, reason: 'Bye', notes: '', timestamp: 0 }
        : null,
      bye,
      round: 0,
      matchIndex: i,
    })
  }

  const rounds: BracketMatch[][] = [round1]
  let prevCount = round1.length
  let rIdx = 1
  while (prevCount > 1) {
    const cnt = prevCount / 2
    const round: BracketMatch[] = []
    for (let i = 0; i < cnt; i++) {
      round.push({
        id: newMatchId('b'),
        p1Id: null, p2Id: null,
        result: null, bye: false,
        round: rIdx, matchIndex: i,
      })
    }
    rounds.push(round)
    prevCount = cnt
    rIdx++
  }

  // Auto-advance byes in round 0
  round1.forEach(m => { if (m.bye) advanceWinner(rounds, m) })

  return rounds
}

export function advanceWinner(rounds: BracketMatch[][], match: BracketMatch): void {
  if (!match.result?.winner) return
  const nextR = match.round + 1
  if (nextR >= rounds.length) return
  const nm = rounds[nextR][Math.floor(match.matchIndex / 2)]
  if (match.matchIndex % 2 === 0) nm.p1Id = match.result.winner
  else nm.p2Id = match.result.winner
}

export function clearDownstream(rounds: BracketMatch[][], match: BracketMatch): void {
  const nextR = match.round + 1
  if (nextR >= rounds.length) return
  const nm = rounds[nextR][Math.floor(match.matchIndex / 2)]
  if (match.matchIndex % 2 === 0) nm.p1Id = null
  else nm.p2Id = null
  if (nm.result) {
    nm.result = null
    clearDownstream(rounds, nm)
  }
}

// ── ROUND ROBIN ───────────────────────────────────────────
export function generateRoundRobin(players: Player[]): PointsMatch[] {
  const matches: PointsMatch[] = []
  for (let i = 0; i < players.length; i++) {
    for (let j = i + 1; j < players.length; j++) {
      matches.push({
        id: newMatchId('r'),
        p1Id: players[i].id,
        p2Id: players[j].id,
        result: null,
      })
    }
  }
  return matches
}

// ── STANDINGS ────────────────────────────────────────────
export function calcStandings(players: Player[], matches: PointsMatch[]): StandingEntry[] {
  const s: Record<string, StandingEntry> = {}
  players.forEach(p => { s[p.id] = { player: p, wins: 0, draws: 0, losses: 0, points: 0, played: 0 } })

  matches.forEach(m => {
    if (!m.result) return
    const { winner } = m.result
    s[m.p1Id].played++
    s[m.p2Id].played++
    if (winner === 'draw') {
      s[m.p1Id].draws++; s[m.p2Id].draws++
      s[m.p1Id].points += 0.5; s[m.p2Id].points += 0.5
    } else if (winner === m.p1Id) {
      s[m.p1Id].wins++; s[m.p2Id].losses++
      s[m.p1Id].points += 1
    } else {
      s[m.p2Id].wins++; s[m.p1Id].losses++
      s[m.p2Id].points += 1
    }
  })

  return Object.values(s).sort((a, b) => b.points - a.points || b.wins - a.wins || a.losses - b.losses)
}

// ── END REASONS ──────────────────────────────────────────
export const END_REASONS: Record<string, Record<string, string[]>> = {
  chess: {
    win: ['Checkmate', 'Resignation', 'Time forfeit', 'Opponent forfeit'],
    draw: ['Stalemate', 'Draw by agreement', 'Threefold repetition', '50-move rule', 'Insufficient material'],
  },
  checkers: {
    win: ['All pieces captured', 'No legal moves (blocked)', 'Resignation', 'Time forfeit', 'Opponent forfeit'],
    draw: ['Draw by agreement', 'No progress (repetition)'],
  },
}

// ── BRACKET LAYOUT ───────────────────────────────────────
export const BK = { MW: 192, MH: 76, HG: 60, VG: 10 }

export interface BracketLayout {
  positions: { x: number; y: number }[][]
  yCenters: number[][]
  totalWidth: number
  totalHeight: number
}

export function computeBracketLayout(rounds: BracketMatch[][]): BracketLayout {
  const { MW, MH, HG, VG } = BK
  const positions: { x: number; y: number }[][] = []
  const yCenters: number[][] = []

  for (let r = 0; r < rounds.length; r++) {
    positions.push([])
    yCenters.push([])
    for (let m = 0; m < rounds[r].length; m++) {
      let yc: number
      if (r === 0) {
        yc = m * (MH + VG) + MH / 2
      } else {
        yc = (yCenters[r - 1][2 * m] + yCenters[r - 1][2 * m + 1]) / 2
      }
      yCenters[r].push(yc)
      positions[r].push({ x: r * (MW + HG), y: yc - MH / 2 })
    }
  }

  return {
    positions,
    yCenters,
    totalWidth: rounds.length * (MW + HG) - HG + 24,
    totalHeight: rounds[0].length * (MH + VG) - VG + 24,
  }
}
