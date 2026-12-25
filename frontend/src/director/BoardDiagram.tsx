import type { ReactNode } from 'react'
import { Plus } from 'lucide-react'
import { scoring, type Board } from './model'
import { Suit, suits } from './Suits'
import { LeadNotice, useLeadScores } from './OpeningLeads'

const directions = ['N', 'W', 'E', 'S']
const zones: Record<string, string> = { '-': 'Никто', NO_ONE: 'Никто', ALL: 'Все' }

export function HandCards({ hand, direction = '' }: { hand: string, direction?: string }) {
  const scores = useLeadScores(direction)
  const groups = hand.trim().toUpperCase().split('.')
  return <span className={scores ? 'hand-cards with-leads' : 'hand-cards'}>
    {suits.map(([code], i) => <span key={code}><Suit code={code}/>
      {scores && groups[i] ? <span className="lead-ranks">{groups[i].split('').map(rank => {
        const score = scores[code + rank]
        return <span key={rank} className="lead-card">
          <b className={score === 0 ? 'exact' : score > 0 ? 'over' : 'down'}>
            {score === 0 ? '=' : score > 0 ? '+' + score : score}
          </b>
          {rank === 'T' ? '10' : rank}
        </span>
      })}</span> : <span>{groups[i]?.replaceAll('T', '10') || '—'}</span>}
    </span>)}
  </span>
}

function Analysis({ data }: { data: NonNullable<Board['doubleDummy']> }) {
  return <div className="analysis">
    <strong>Взятки на открытых картах</strong>
    <div>{['NS', 'EW'].map(axis => <table key={axis} aria-label={'Минимакс ' + axis}>
      <thead><tr><th/><th scope="col">БК</th>{suits.map(([code]) => <th scope="col" key={code}><Suit code={code}/></th>)}</tr></thead>
      <tbody>{axis.split('').map(side => {
        const row = data.tricks[side]
        return <tr key={side}><th scope="row">{side}</th>
          <td>{row.noTrump}</td><td>{row.spades}</td><td>{row.hearts}</td><td>{row.diamonds}</td><td>{row.clubs}</td></tr>
      })}</tbody>
    </table>)}</div>
  </div>
}

export function BoardDiagram({ board, countType, onHand, locked, children }: {
  board: Board, countType: string, onHand?: (direction: string) => void, locked?: boolean, children?: ReactNode
}) {
  const dealer = board.dealer.toUpperCase()
  const zone = board.vulnerable.toUpperCase()
  return <aside className="deal-card">
    <dl className="deal-meta">
      <div><dt>ID</dt><dd>{board.id}</dd></div>
      <div><dt>Сдающий</dt><dd>{dealer}</dd></div>
      <div><dt>Зональность</dt><dd>{zones[zone] ?? zone}</dd></div>
      <div><dt>Подсчёт</dt><dd>{scoring(countType) === 'MP' ? 'MP (%)' : 'IMP'}</dd></div>
    </dl>
    <LeadNotice/>
    {(board.deal || onHand) && <div className="hands">
      {directions.map(dir => {
        const hand = board.deal?.hands[dir]
        const cards = hand ? <HandCards hand={hand} direction={dir}/> : onHand
          ? <span className="empty-hand"><Plus/>Ввести руку</span> : <span>—</span>
        return onHand ? <button className="seat" data-dir={dir} key={dir} disabled={!!hand && locked}
          aria-label={'Рука ' + dir + (hand ? ', ' + hand : ', ввести карты')} onClick={() => onHand(dir)}>{cards}</button>
          : <div className="seat" data-dir={dir} key={dir}>{cards}</div>
      })}
      <div className="compass">
        {directions.map(dir => <span key={dir} data-dir={dir} data-dealer={dir === dealer}
          data-vulnerable={zone === 'ALL' || (zone === 'NS' || zone === 'EW') && zone.includes(dir)}>{dir}</span>)}
        <b>{board.number}</b>
      </div>
    </div>}
    {board.doubleDummy && <Analysis data={board.doubleDummy}/>}
    {children}
  </aside>
}
