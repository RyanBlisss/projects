import { useState, useMemo } from 'react'
import type { Player, PointsMatch, PointsFilter } from '../types'
import { calcStandings } from '../utils'

interface Props {
  players: Player[]
  matches: PointsMatch[]
  playerName: (id: string) => string
  onMatchClick: (match: PointsMatch) => void
  recentlyRecorded: Set<string>
}

function scoreLabel(match: PointsMatch): string {
  if (!match.result) return 'vs'
  if (match.result.winner === 'draw') return '½–½'
  return match.result.winner === match.p1Id ? '1–0' : '0–1'
}

export function PointsLeague({ players, matches, playerName, onMatchClick, recentlyRecorded }: Props) {
  const [filter, setFilter] = useState<PointsFilter>('all')

  const standings = useMemo(() => calcStandings(players, matches), [players, matches])

  // Key changes when points change → re-animates tbody rows
  const standingsKey = standings.map(s => `${s.player.id}:${s.points}`).join(',')

  const filtered = useMemo(() => {
    if (filter === 'pending') return matches.filter(m => !m.result)
    if (filter === 'done') return matches.filter(m => !!m.result)
    return matches
  }, [matches, filter])

  return (
    <div className="points-layout">
      {/* Standings */}
      <div>
        <div className="card">
          <div className="card-header">Standings</div>
          <table className="standings-table">
            <thead>
              <tr>
                <th>#</th><th>Player</th><th>W</th><th>D</th><th>L</th><th>Pts</th>
              </tr>
            </thead>
            <tbody key={standingsKey}>
              {standings.length === 0 ? (
                <tr>
                  <td colSpan={6} style={{ textAlign: 'center', color: 'var(--dim)', padding: 14 }}>
                    No data yet
                  </td>
                </tr>
              ) : standings.map((s, i) => (
                <tr
                  key={s.player.id}
                  className="standings-row"
                  style={{ animationDelay: `${i * 45}ms` }}
                >
                  <td className="rank">{i + 1}</td>
                  <td>{s.player.name}</td>
                  <td>{s.wins}</td>
                  <td>{s.draws}</td>
                  <td>{s.losses}</td>
                  <td className="pts">
                    <span
                      key={s.points}
                      className="pts-value"
                    >
                      {s.points % 1 === 0 ? s.points : s.points.toFixed(1)}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      {/* Match list */}
      <div>
        <div className="card">
          <div className="filter-bar">
            {(['all', 'pending', 'done'] as PointsFilter[]).map(f => (
              <button
                key={f}
                className={`filter-btn${filter === f ? ' active' : ''}`}
                onClick={() => setFilter(f)}
              >
                {f.charAt(0).toUpperCase() + f.slice(1)}
              </button>
            ))}
          </div>
          <div className="matches-list">
            {filtered.length === 0 ? (
              <div style={{ padding: 18, textAlign: 'center', color: 'var(--dim)', fontSize: '0.88rem' }}>
                No matches here
              </div>
            ) : filtered.map((match, i) => {
              const done = !!match.result
              const p1win = done && match.result?.winner === match.p1Id
              const p2win = done && match.result?.winner === match.p2Id
              const isRecorded = recentlyRecorded.has(match.id)
              return (
                <div
                  key={match.id}
                  className={`match-row${done ? ' done' : ''}`}
                  style={{
                    animationDelay: `${i * 35}ms`,
                    ...(isRecorded ? { background: 'rgba(201,162,39,0.08)', transition: 'background 1.2s ease' } : {}),
                  }}
                  onClick={() => onMatchClick(match)}
                >
                  <div className="status-dot" />
                  <div className={`pname${p1win ? ' win' : done ? ' lose' : ''}`}>
                    {playerName(match.p1Id)}
                  </div>
                  <div className="score-lbl">{scoreLabel(match)}</div>
                  <div className={`pname${p2win ? ' win' : done ? ' lose' : ''}`} style={{ textAlign: 'right' }}>
                    {playerName(match.p2Id)}
                  </div>
                  {done && match.result?.game && (
                    <span style={{ fontSize: '0.85rem', flexShrink: 0 }}>
                      {match.result.game === 'chess' ? '♟' : '🔴'}
                    </span>
                  )}
                </div>
              )
            })}
          </div>
        </div>
      </div>
    </div>
  )
}
