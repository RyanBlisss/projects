export interface Player {
  id: string
  name: string
}

export type GameType = 'chess' | 'checkers'

export interface MatchResult {
  winner: string // player id | 'draw'
  game: GameType
  duration: number | null // seconds
  reason: string
  notes: string
  timestamp: number
}

export interface BracketMatch {
  id: string
  p1Id: string | null
  p2Id: string | null
  result: MatchResult | null
  bye: boolean
  round: number
  matchIndex: number
}

export interface PointsMatch {
  id: string
  p1Id: string
  p2Id: string
  result: MatchResult | null
}

export interface StandingEntry {
  player: Player
  wins: number
  draws: number
  losses: number
  points: number
  played: number
}

export interface ModalTarget {
  matchId: string
  tournament: 'bracket' | 'points'
  p1Id: string
  p2Id: string
  existingResult: MatchResult | null
}

export type Tab = 'bracket' | 'points'
export type PointsFilter = 'all' | 'pending' | 'done'
