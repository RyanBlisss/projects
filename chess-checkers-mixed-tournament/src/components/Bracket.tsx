import { useMemo } from 'react'
import type { BracketMatch, MatchResult } from '../types'
import { computeBracketLayout, formatDuration, BK } from '../utils'

interface Props {
  rounds: BracketMatch[][]
  playerName: (id: string | null) => string
  onMatchClick: (match: BracketMatch) => void
  recentlyRecorded: Set<string>
}

function roundLabel(r: number, total: number): string {
  const fromEnd = total - 1 - r
  if (fromEnd === 0) return 'Final'
  if (fromEnd === 1) return 'Semi-Final'
  if (fromEnd === 2) return 'Quarter-Final'
  return `Round ${r + 1}`
}

function ConnectorLines({ rounds, positions, yCenters, totalWidth, totalHeight }: {
  rounds: BracketMatch[][]
  positions: { x: number; y: number }[][]
  yCenters: number[][]
  totalWidth: number
  totalHeight: number
}) {
  const { MW, HG } = BK
  const lines: React.ReactNode[] = []

  for (let r = 1; r < rounds.length; r++) {
    for (let m = 0; m < rounds[r].length; m++) {
      const f1 = 2 * m, f2 = 2 * m + 1
      if (f2 >= rounds[r - 1].length) continue

      const parentYc = yCenters[r][m]
      const parentX = positions[r][m].x
      const feederXr = positions[r - 1][f1].x + MW
      const f1Yc = yCenters[r - 1][f1]
      const f2Yc = yCenters[r - 1][f2]
      const midX = feederXr + HG / 2

      lines.push(
        <line key={`${r}-${m}-a`} x1={feederXr} y1={f1Yc} x2={midX} y2={f1Yc} />,
        <line key={`${r}-${m}-b`} x1={feederXr} y1={f2Yc} x2={midX} y2={f2Yc} />,
        <line key={`${r}-${m}-c`} x1={midX} y1={f1Yc} x2={midX} y2={f2Yc} />,
        <line key={`${r}-${m}-d`} x1={midX} y1={parentYc} x2={parentX} y2={parentYc} />,
      )
    }
  }

  return (
    <svg
      style={{ position: 'absolute', top: 0, left: 0, pointerEvents: 'none', zIndex: 0 }}
      width={totalWidth}
      height={totalHeight}
    >
      <g stroke="rgba(201,162,39,0.18)" strokeWidth={1.5} fill="none">
        {lines}
      </g>
    </svg>
  )
}

function MatchMeta({ result, bye, clickable }: { result: MatchResult | null; bye: boolean; clickable: boolean }) {
  if (bye) return (
    <div className="match-meta">
      <em style={{ fontSize: '0.68rem' }}>Bye – auto advance</em>
    </div>
  )
  if (result) return (
    <div className="match-meta">
      {result.game && (
        <span className={`game-badge ${result.game}`}>
          {result.game === 'chess' ? '♟' : '🔴'} {result.game}
        </span>
      )}
      {result.duration && <span>{formatDuration(result.duration)}</span>}
      {result.reason && <span>{result.reason}</span>}
    </div>
  )
  if (clickable) return (
    <div className="match-meta" style={{ color: 'var(--gold-d)' }}>Click to record</div>
  )
  return <div className="match-meta">Awaiting players</div>
}

function MatchCardEl({ match, pos, staggerDelay, playerName, onClick, isRecorded }: {
  match: BracketMatch
  pos: { x: number; y: number }
  staggerDelay: number
  playerName: (id: string | null) => string
  onClick: () => void
  isRecorded: boolean
}) {
  const { MW, MH } = BK
  const done = !!match.result
  const clickable = !match.bye && !!match.p1Id && !!match.p2Id

  const p1Win = done && match.result?.winner === match.p1Id
  const p2Win = done && match.result?.winner === match.p2Id

  const p1Class = ['match-player', !match.p1Id ? 'tbd' : '', p1Win ? 'win' : (done ? 'lose' : '')].filter(Boolean).join(' ')
  const p2Class = ['match-player', !match.p2Id ? 'tbd' : '', p2Win ? 'win' : (done ? 'lose' : '')].filter(Boolean).join(' ')

  const cardClass = [
    'match-card',
    done ? 'done' : '',
    match.bye ? 'bye' : '',
    clickable ? 'clickable' : '',
    isRecorded ? 'recorded' : '',
  ].filter(Boolean).join(' ')

  return (
    <div
      className={cardClass}
      style={{
        left: pos.x,
        top: pos.y,
        width: MW,
        height: MH,
        animationDelay: isRecorded ? '0ms' : `${staggerDelay}ms`,
      }}
      onClick={clickable ? onClick : undefined}
    >
      <div className={p1Class}>
        <span className="match-player-name">{playerName(match.p1Id)}</span>
        {p1Win && <span className="match-check">✓</span>}
      </div>
      <div className="match-divider" />
      <div className={p2Class}>
        <span className="match-player-name">{playerName(match.p2Id)}</span>
        {p2Win && <span className="match-check">✓</span>}
      </div>
      <MatchMeta result={match.result} bye={match.bye} clickable={clickable} />
    </div>
  )
}

export function Bracket({ rounds, playerName, onMatchClick, recentlyRecorded }: Props) {
  const layout = useMemo(() => computeBracketLayout(rounds), [rounds])

  if (!rounds.length) return <p style={{ color: 'var(--dim)' }}>No bracket data.</p>

  // Compute stagger: cards appear left-to-right, round by round
  const r0count = rounds[0].length

  return (
    <div className="bracket-scroll">
      {/* Round labels */}
      <div style={{ position: 'relative', height: 26, width: layout.totalWidth, marginBottom: 6 }}>
        {rounds.map((_, r) => (
          <div
            key={r}
            className="round-label"
            style={{
              left: layout.positions[r][0].x,
              width: BK.MW,
              animationDelay: `${r * 80}ms`,
            }}
          >
            {roundLabel(r, rounds.length)}
          </div>
        ))}
      </div>

      {/* Bracket canvas */}
      <div style={{ position: 'relative', width: layout.totalWidth, height: layout.totalHeight }}>
        <ConnectorLines rounds={rounds} {...layout} />
        {rounds.flatMap((round, r) =>
          round.map(match => {
            // Stagger: round 0 first (0..n), then round 1 offset, etc.
            const baseDelay = r * r0count * 55 + match.matchIndex * 55 + r * 120
            return (
              <MatchCardEl
                key={match.id}
                match={match}
                pos={layout.positions[r][match.matchIndex]}
                staggerDelay={baseDelay}
                playerName={playerName}
                onClick={() => onMatchClick(match)}
                isRecorded={recentlyRecorded.has(match.id)}
              />
            )
          })
        )}
      </div>
    </div>
  )
}
