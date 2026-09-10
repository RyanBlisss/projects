import type { BracketMatch, PointsMatch } from '../types'
import { formatDuration } from '../utils'

interface HistoryEntry {
  matchId: string
  p1Name: string
  p2Name: string
  tournament: 'bracket' | 'points'
  winner: string
  game: string | null
  duration: number | null
  reason: string
  notes: string
  timestamp: number
}

interface Props {
  bracketRounds: BracketMatch[][]
  pointsMatches: PointsMatch[]
  playerName: (id: string | null) => string
  onClose: () => void
}

export function HistoryPanel({ bracketRounds, pointsMatches, playerName, onClose }: Props) {
  const entries: HistoryEntry[] = []

  bracketRounds.flat().forEach(m => {
    if (!m.result || m.bye) return
    const r = m.result
    entries.push({
      matchId: m.id,
      p1Name: playerName(m.p1Id),
      p2Name: playerName(m.p2Id),
      tournament: 'bracket',
      winner: r.winner === 'draw' ? 'draw' : playerName(r.winner),
      game: r.game,
      duration: r.duration,
      reason: r.reason,
      notes: r.notes,
      timestamp: r.timestamp,
    })
  })

  pointsMatches.forEach(m => {
    if (!m.result) return
    const r = m.result
    entries.push({
      matchId: m.id,
      p1Name: playerName(m.p1Id),
      p2Name: playerName(m.p2Id),
      tournament: 'points',
      winner: r.winner === 'draw' ? 'draw' : playerName(r.winner),
      game: r.game,
      duration: r.duration,
      reason: r.reason,
      notes: r.notes,
      timestamp: r.timestamp,
    })
  })

  entries.sort((a, b) => b.timestamp - a.timestamp)

  return (
    <div className="history-panel">
      <div className="history-panel-header">
        <span className="history-panel-title">Match History</span>
        <button className="history-close" onClick={onClose}>×</button>
      </div>
      <div className="history-list">
        {entries.length === 0 ? (
          <div className="history-empty">No matches recorded yet</div>
        ) : entries.map((e, i) => {
          const resultStr = e.winner === 'draw' ? 'Draw' : `${e.winner} won`
          const parts = [
            e.game ? (e.game === 'chess' ? '♟ Chess' : '🔴 Checkers') : null,
            e.duration ? formatDuration(e.duration) : null,
            e.reason || null,
          ].filter(Boolean).join(' · ')

          return (
            <div
              key={`${e.matchId}-${e.timestamp}`}
              className="history-item"
              style={{ animationDelay: `${i * 40}ms` }}
            >
              <div className="history-match">{e.p1Name} vs {e.p2Name}</div>
              <div className="history-details">
                <span className={`history-tag ${e.tournament}`}>
                  {e.tournament === 'bracket' ? 'Bracket' : 'League'}
                </span>
                {resultStr}{parts ? ` · ${parts}` : ''}
                {e.notes && (
                  <><br /><em style={{ fontSize: '0.74rem' }}>{e.notes}</em></>
                )}
              </div>
            </div>
          )
        })}
      </div>
    </div>
  )
}
