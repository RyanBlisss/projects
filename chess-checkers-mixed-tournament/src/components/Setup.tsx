import { useState, useRef } from 'react'
import type { Player } from '../types'

interface Props {
  players: Player[]
  onAdd: (name: string) => boolean
  onRemove: (id: string) => void
  onBegin: () => void
  leaving?: boolean
}

export function Setup({ players, onAdd, onRemove, onBegin, leaving = false }: Props) {
  const [value, setValue] = useState('')
  const [shake, setShake] = useState(false)
  const inputRef = useRef<HTMLInputElement>(null)

  function handleAdd() {
    const ok = onAdd(value)
    if (ok) {
      setValue('')
      inputRef.current?.focus()
    } else {
      setShake(true)
      setTimeout(() => setShake(false), 600)
      inputRef.current?.select()
    }
  }

  function handleKey(e: React.KeyboardEvent) {
    if (e.key === 'Enter') handleAdd()
  }

  return (
    <div className={`setup-screen${leaving ? ' leaving' : ''}`}>
      <div className="setup-card">
        <h1 className="setup-title">GAME DAY</h1>
        <p className="setup-subtitle">Tournament Organiser · Chess &amp; Checkers</p>
        <div className="divider" />

        <p className="label">Add Players</p>
        <div className="input-row">
          <input
            ref={inputRef}
            className={`text-input${shake ? ' error' : ''}`}
            type="text"
            placeholder="Player name…"
            maxLength={24}
            value={value}
            onChange={e => setValue(e.target.value)}
            onKeyDown={handleKey}
            autoFocus
          />
          <button className="btn" onClick={handleAdd}>Add</button>
        </div>

        <div className="chips">
          {players.map(p => (
            <div key={p.id} className="chip">
              <span>{p.name}</span>
              <button className="chip-remove" onClick={() => onRemove(p.id)}>×</button>
            </div>
          ))}
        </div>
        <p className="player-count">
          {players.length} player{players.length !== 1 ? 's' : ''} registered
        </p>

        <div className="divider" />
        <div className="begin-row">
          <button
            className="btn btn-gold"
            disabled={players.length < 2}
            onClick={onBegin}
          >
            Begin Tournament →
          </button>
        </div>
      </div>
    </div>
  )
}
