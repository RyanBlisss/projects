import { useState, useRef } from 'react'
import type { Tab, ModalTarget, MatchResult, BracketMatch, PointsMatch } from './types'
import { useTournament } from './hooks/useTournament'
import { Setup } from './components/Setup'
import { Bracket } from './components/Bracket'
import { PointsLeague } from './components/PointsLeague'
import { MatchModal } from './components/MatchModal'
import { HistoryPanel } from './components/HistoryPanel'

type Phase = 'setup' | 'leaving' | 'tournament'

export default function App() {
  const tournament = useTournament()
  const [phase, setPhase] = useState<Phase>('setup')
  const [tab, setTab] = useState<Tab>('bracket')
  const [modal, setModal] = useState<ModalTarget | null>(null)
  const [historyOpen, setHistoryOpen] = useState(false)
  const [recentlyRecorded, setRecentlyRecorded] = useState<Set<string>>(new Set())
  const flashTimers = useRef<Map<string, ReturnType<typeof setTimeout>>>(new Map())

  function handleBegin() {
    tournament.beginTournament()
    setPhase('leaving')
    setTimeout(() => setPhase('tournament'), 420)
  }

  function openBracketModal(match: BracketMatch) {
    setModal({
      matchId: match.id,
      tournament: 'bracket',
      p1Id: match.p1Id!,
      p2Id: match.p2Id!,
      existingResult: match.result,
    })
  }

  function openPointsModal(match: PointsMatch) {
    setModal({
      matchId: match.id,
      tournament: 'points',
      p1Id: match.p1Id,
      p2Id: match.p2Id,
      existingResult: match.result,
    })
  }

  function handleRecord(matchId: string, t: 'bracket' | 'points', result: MatchResult) {
    if (t === 'bracket') tournament.recordBracketMatch(matchId, result)
    else tournament.recordPointsMatch(matchId, result)
    setModal(null)

    // Flash animation on the recorded match card
    if (flashTimers.current.has(matchId)) {
      clearTimeout(flashTimers.current.get(matchId)!)
    }
    setRecentlyRecorded(prev => new Set([...prev, matchId]))
    const timer = setTimeout(() => {
      setRecentlyRecorded(prev => {
        const next = new Set(prev)
        next.delete(matchId)
        return next
      })
      flashTimers.current.delete(matchId)
    }, 1500)
    flashTimers.current.set(matchId, timer)
  }

  const allBracket = tournament.bracketRounds.flat().filter(m => !m.bye)
  const doneBracket = allBracket.filter(m => m.result)
  const donePoints = tournament.pointsMatches.filter(m => m.result)

  if (phase === 'setup' || phase === 'leaving') {
    return (
      <Setup
        players={tournament.players}
        onAdd={tournament.addPlayer}
        onRemove={tournament.removePlayer}
        onBegin={handleBegin}
        leaving={phase === 'leaving'}
      />
    )
  }

  return (
    <>
      <div className="tourn-shell">
        <div className="tourn-header">
          <div className="tourn-title">♟ Game Day Tournament</div>
          <div className="tourn-stats">
            <span>Bracket: <strong>{doneBracket.length}/{allBracket.length}</strong></span>
            <span>League: <strong>{donePoints.length}/{tournament.pointsMatches.length}</strong></span>
            <span><strong>{tournament.players.length}</strong> players</span>
          </div>
        </div>

        <div className="tab-bar">
          {(['bracket', 'points'] as Tab[]).map(t => (
            <button
              key={t}
              className={`tab-btn${tab === t ? ' active' : ''}`}
              onClick={() => setTab(t)}
            >
              {t === 'bracket' ? 'Elimination Bracket' : 'Points League'}
            </button>
          ))}
        </div>

        {/* key forces remount + re-animation on tab switch */}
        <div key={tab} className="tab-content">
          {tab === 'bracket' ? (
            <Bracket
              rounds={tournament.bracketRounds}
              playerName={tournament.playerName}
              onMatchClick={openBracketModal}
              recentlyRecorded={recentlyRecorded}
            />
          ) : (
            <PointsLeague
              players={tournament.players}
              matches={tournament.pointsMatches}
              playerName={tournament.playerName}
              onMatchClick={openPointsModal}
              recentlyRecorded={recentlyRecorded}
            />
          )}
        </div>
      </div>

      <button
        className="history-toggle"
        onClick={() => setHistoryOpen(o => !o)}
      >
        Match Log {historyOpen ? '↓' : '↑'}
      </button>

      {historyOpen && (
        <HistoryPanel
          bracketRounds={tournament.bracketRounds}
          pointsMatches={tournament.pointsMatches}
          playerName={tournament.playerName}
          onClose={() => setHistoryOpen(false)}
        />
      )}

      {modal && (
        <MatchModal
          target={modal}
          playerName={id => tournament.playerName(id)}
          onRecord={handleRecord}
          onClose={() => setModal(null)}
        />
      )}
    </>
  )
}
