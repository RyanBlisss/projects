import { useState, useEffect } from 'react'
import type { MatchResult, GameType, ModalTarget } from '../types'
import { useTimer } from '../hooks/useTimer'
import { END_REASONS } from '../utils'

interface Props {
  target: ModalTarget
  playerName: (id: string) => string
  onRecord: (matchId: string, tournament: 'bracket' | 'points', result: MatchResult) => void
  onClose: () => void
}

type WinnerKey = 'p1' | 'draw' | 'p2'

export function MatchModal({ target, playerName, onRecord, onClose }: Props) {
  const { matchId, tournament, p1Id, p2Id, existingResult } = target
  const timer = useTimer()

  const [game, setGame] = useState<GameType>(existingResult?.game ?? 'chess')
  const [winner, setWinner] = useState<WinnerKey | null>(() => {
    if (!existingResult) return null
    if (existingResult.winner === p1Id) return 'p1'
    if (existingResult.winner === p2Id) return 'p2'
    if (existingResult.winner === 'draw') return 'draw'
    return null
  })
  const [reason, setReason] = useState(existingResult?.reason ?? '')
  const [notes, setNotes] = useState(existingResult?.notes ?? '')
  const [manualMin, setManualMin] = useState<string>('')
  const [manualSec, setManualSec] = useState<string>('')
  const [error, setError] = useState('')

  // Pre-fill timer / manual from existing result
  useEffect(() => {
    if (existingResult?.duration) {
      timer.setTo(existingResult.duration)
      setManualMin(String(Math.floor(existingResult.duration / 60)))
      setManualSec(String(existingResult.duration % 60))
    }
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [])

  const winnerType = winner === 'draw' ? 'draw' : winner ? 'win' : null
  const reasons = winnerType ? (END_REASONS[game]?.[winnerType] ?? []) : []

  // Reset reason when game or winner changes
  useEffect(() => {
    setReason(prev => (reasons.includes(prev) ? prev : ''))
  }, [game, winner]) // eslint-disable-line

  function getDuration(): number | null {
    if (timer.elapsed > 0) return timer.elapsed
    const m = parseInt(manualMin) || 0
    const s = parseInt(manualSec) || 0
    return m || s ? m * 60 + s : null
  }

  function handleRecord() {
    if (!winner) { setError('Select a result first.'); return }
    setError('')
    const winnerId = winner === 'draw' ? 'draw' : winner === 'p1' ? p1Id : p2Id
    const result: MatchResult = {
      winner: winnerId,
      game,
      duration: getDuration(),
      reason,
      notes: notes.trim(),
      timestamp: Date.now(),
    }
    timer.stop()
    onRecord(matchId, tournament, result)
  }

  function handleTimerStop() {
    timer.stop()
    if (timer.elapsed > 0) {
      setManualMin(String(Math.floor(timer.elapsed / 60)))
      setManualSec(String(timer.elapsed % 60))
    }
  }

  return (
    <div className="modal-overlay" onClick={e => e.target === e.currentTarget && onClose()}>
      <div className="modal-dialog">
        <div className="modal-header">
          <div className="modal-title">{playerName(p1Id)} vs {playerName(p2Id)}</div>
          <div className="modal-subtitle">
            {tournament === 'bracket' ? 'Elimination Bracket' : 'Points League'}
          </div>
        </div>

        <div className="modal-body">
          {/* Game */}
          <div className="form-group">
            <div className="form-label">Game</div>
            <div className="toggle-group">
              <button
                className={`toggle-btn${game === 'chess' ? ' active-chess' : ''}`}
                onClick={() => setGame('chess')}
              >
                ♟ Chess
              </button>
              <button
                className={`toggle-btn${game === 'checkers' ? ' active-checkers' : ''}`}
                onClick={() => setGame('checkers')}
              >
                🔴 Checkers
              </button>
            </div>
          </div>

          {/* Timer */}
          <div className="form-group">
            <div className="form-label">Duration</div>
            <div className="timer-row">
              <div className={`timer-display${timer.running ? ' running' : ''}`}>
                {timer.display}
              </div>
              <div className="timer-btns">
                {!timer.running ? (
                  <button className="btn btn-sm" onClick={timer.start}>Start</button>
                ) : (
                  <button className="btn btn-sm" onClick={handleTimerStop}>Stop</button>
                )}
                <button className="btn btn-sm" onClick={() => { timer.reset(); setManualMin(''); setManualSec('') }}>
                  Reset
                </button>
              </div>
            </div>
            <div className="dur-manual">
              <small>Or manual:</small>
              <input
                className="small-input"
                type="number"
                min={0}
                max={999}
                placeholder="m"
                value={manualMin}
                onChange={e => setManualMin(e.target.value)}
              />
              <small>m</small>
              <input
                className="small-input"
                type="number"
                min={0}
                max={59}
                placeholder="s"
                value={manualSec}
                onChange={e => setManualSec(e.target.value)}
              />
              <small>s</small>
            </div>
          </div>

          {/* Winner */}
          <div className="form-group">
            <div className="form-label">Result</div>
            <div className="winner-btns">
              <button
                className={`winner-btn${winner === 'p1' ? ' selected-player' : ''}`}
                onClick={() => setWinner('p1')}
              >
                {playerName(p1Id)}<br />
                <small style={{ color: 'var(--dim)', fontSize: '0.72rem' }}>wins</small>
              </button>
              <button
                className={`winner-btn${winner === 'draw' ? ' selected-draw' : ''}`}
                onClick={() => setWinner('draw')}
              >
                Draw
              </button>
              <button
                className={`winner-btn${winner === 'p2' ? ' selected-player' : ''}`}
                onClick={() => setWinner('p2')}
              >
                {playerName(p2Id)}<br />
                <small style={{ color: 'var(--dim)', fontSize: '0.72rem' }}>wins</small>
              </button>
            </div>
            {error && <p style={{ color: 'var(--red)', fontSize: '0.82rem', marginTop: 4 }}>{error}</p>}
          </div>

          {/* End reason */}
          <div className="form-group">
            <div className="form-label">Reason for End</div>
            <select
              className="form-select"
              value={reason}
              onChange={e => setReason(e.target.value)}
              disabled={!winner}
            >
              <option value="">Select reason…</option>
              {reasons.map(r => <option key={r} value={r}>{r}</option>)}
            </select>
          </div>

          {/* Notes */}
          <div className="form-group">
            <div className="form-label">Notes (optional)</div>
            <textarea
              className="form-textarea"
              placeholder="Remarks, disputes, drama…"
              value={notes}
              onChange={e => setNotes(e.target.value)}
            />
          </div>
        </div>

        <div className="modal-footer">
          <button className="btn" onClick={onClose}>Cancel</button>
          <button className="btn btn-gold" onClick={handleRecord}>Record Result</button>
        </div>
      </div>
    </div>
  )
}
