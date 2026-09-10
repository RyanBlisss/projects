import { useState, useCallback } from 'react'
import type { Player, BracketMatch, PointsMatch, MatchResult } from '../types'
import {
  newPlayerId,
  generateBracket,
  generateRoundRobin,
  advanceWinner,
  clearDownstream,
} from '../utils'

export function useTournament() {
  const [players, setPlayers] = useState<Player[]>([])
  const [bracketRounds, setBracketRounds] = useState<BracketMatch[][]>([])
  const [pointsMatches, setPointsMatches] = useState<PointsMatch[]>([])

  const addPlayer = useCallback((name: string): boolean => {
    const trimmed = name.trim()
    if (!trimmed) return false
    if (players.some(p => p.name.toLowerCase() === trimmed.toLowerCase())) return false
    setPlayers(prev => [...prev, { id: newPlayerId(), name: trimmed }])
    return true
  }, [players])

  const removePlayer = useCallback((id: string) => {
    setPlayers(prev => prev.filter(p => p.id !== id))
  }, [])

  const beginTournament = useCallback(() => {
    const rounds = generateBracket(players)
    const rrMatches = generateRoundRobin(players)
    setBracketRounds(rounds)
    setPointsMatches(rrMatches)
  }, [players])

  const recordBracketMatch = useCallback((matchId: string, result: MatchResult) => {
    setBracketRounds(prev => {
      // Deep clone
      const rounds: BracketMatch[][] = prev.map(r => r.map(m => ({ ...m, result: m.result ? { ...m.result } : null })))
      const match = rounds.flat().find(m => m.id === matchId)
      if (!match) return prev

      const oldWinner = match.result?.winner
      match.result = result

      if (oldWinner && oldWinner !== result.winner) {
        clearDownstream(rounds, match)
      }
      advanceWinner(rounds, match)
      return rounds
    })
  }, [])

  const recordPointsMatch = useCallback((matchId: string, result: MatchResult) => {
    setPointsMatches(prev =>
      prev.map(m => m.id === matchId ? { ...m, result } : m)
    )
  }, [])

  const playerById = useCallback((id: string | null): Player | undefined => {
    return players.find(p => p.id === id)
  }, [players])

  const playerName = useCallback((id: string | null): string => {
    if (!id) return 'TBD'
    return players.find(p => p.id === id)?.name ?? 'Unknown'
  }, [players])

  return {
    players,
    bracketRounds,
    pointsMatches,
    addPlayer,
    removePlayer,
    beginTournament,
    recordBracketMatch,
    recordPointsMatch,
    playerById,
    playerName,
  }
}
