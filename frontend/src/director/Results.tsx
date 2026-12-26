import { useState } from 'react'
import { ArrowLeftRight, ChevronDown, Download, Pencil, Plus, Trash2 } from 'lucide-react'
import { useSearchParams } from 'react-router-dom'
import { Skeleton } from '../Skeleton'
import { activePlay, ApiError, currentPath, deskPath, fullName, pairName, points, scoring, td,
  type Entry, type Pair, type Personal, type Protocol, type Rank, type Team, type User } from './model'
import { Empty, Form, Numeric, RecordTable, Table, useDesk, useRemote, useUI } from './ui'
import { usePlanner } from './Movement'
import { BridgeResult, ResultCells, suits } from './Suits'
import { BoardDiagram } from './BoardDiagram'
import { BoardLayout, LeadButton } from './OpeningLeads'

type Pending = { entryId: string, boardNumber: number, submittedBy: User, confirmers: Pair }
type Report = { results: { ranks: Rank[] }, protocols: Protocol[], personalResults: Personal[] }
type TeamReport = {
  standings: { rank: number, team: Team, points: number }[],
  matches: { home: Team, away: Team, homePoints: number, awayPoints: number,
    boards: { board: { number: number }, homePoints?: number, awayPoints?: number, openRoom?: Entry, closedRoom?: Entry }[] }[]
}
type Saved = { points: number, warning?: string }
const directions = ['N', 'E', 'S', 'W']

function Choice({ label, value, set, pairs, prerequisite }: {
  label: string, value: string, set: (s: string) => void, pairs?: Pair[], prerequisite?: string
}) {
  const [hint, setHint] = useState('')
  if (prerequisite) return <label>{label}
    <button className="locked-choice" type="button" onClick={() => setHint(prerequisite)}>Выберите пару<ChevronDown/></button>
    {hint === prerequisite && <small className="choice-hint" role="status">{hint}</small>}
  </label>
  return <label>{label}<select value={value} onChange={e => set(e.target.value)} required disabled={!pairs?.length}>
    <option value="">{!pairs ? 'Загрузка…' : !pairs.length ? 'Нет доступных пар' : 'Выберите пару'}</option>
    {pairs?.map(p => <option key={p.id} value={p.firstPlayer.id}>{pairName(p)}</option>)}
  </select></label>
}

export function EntryForm({ number, previous }: { number?: number, previous?: Entry }) {
  const { api, ask } = useUI()
  const { tournament } = useDesk()
  const [board, setBoard] = useState(String(number ?? ''))
  const [first, setFirst] = useState(previous?.ns.firstPlayer.id || '')
  const [second, setSecond] = useState(previous?.ew.firstPlayer.id || '')
  const contract = previous?.contract.toUpperCase()
  const [level, setLevel] = useState(contract === 'PASS' ? 'pass' : contract?.[0] || '1')
  const lead = previous?.lead
  const path = Number.isInteger(+board) && +board > 0 ? td + '/boards/' + Number(board) : ''
  const pairs = useRemote<Pair[]>(path ? path + '/entry-pairs' : undefined)
  const opponents = useRemote<Pair[]>(first && path ? path + '/entry-pairs?firstPairPlayerId=' + first : undefined)
  const meetings = useRemote<{ ns: Pair, ew: Pair, revision: number | null, round: number }[]>(path && first && second
    ? '/tournaments/' + api.id + '/director/boards/' + Number(board) + '/meetings' : undefined)
  const meeting = meetings.data?.find(m => [m.ns, m.ew].every(p => [first, second].includes(p.firstPlayer.id)))
  const fixed = !!meeting
  const reverse = fixed && meeting.ns.firstPlayer.id !== first
  const pass = level === 'pass'
  const needBoard = !path ? 'Сначала укажите номер сдачи.' : undefined
  return <Form label={meeting?.revision != null ? 'Исправить результат' : 'Записать результат'}
    disabled={!first || !second || !meetings.data || !opponents.data?.some(p => p.firstPlayer.id === second)}
    submit={async form => {
      const entry = pass ? { contract: 'pass', result: 0 } : {
        contract: level + form.get('suit') + form.get('modifier'), declarer: form.get('declarer'),
        lead: String(form.get('leadSuit')) + form.get('leadRank'), result: Number(form.get('result')),
      }
      const body = { entry, firstPairPlayerId: reverse ? second : first, secondPairPlayerId: reverse ? first : second }
      if (meeting?.revision != null) await ask({ title: 'Исправить результат?', accept: 'Исправить',
        content: <p>Сдача № {board} · {pairName(meeting.ns)} и {pairName(meeting.ew)}. Сохранённая запись будет заменена.</p> })
      let saved: Saved
      try { saved = await api.request<Saved>(path + '/entries', 'PUT', body) }
      catch (e) {
        if (!(e instanceof ApiError) || !e.problem.conflicts) throw e
        const conflicts = e.problem.conflicts
        await ask({ title: 'Заменить конфликтующие встречи?', accept: 'Заменить', danger: true, content: <>
          <p>Следующие встречи и их результаты будут удалены.</p>
          {conflicts.map((c,i) => <p key={i}>{pairName(c.ns)} и {pairName(c.ew)} · {c.entry ? <BridgeResult entry={c.entry}/> : 'без записи'}</p>)}</> })
        saved = await api.request<Saved>(path + '/entries', 'PUT', { ...body, confirmedConflicts: conflicts })
      }
      return 'Сдача № ' + board + ' · NS ' + saved.points + (saved.warning ? ' · ' + saved.warning : '')
    }}>
    <label>Сдача<input type="number" value={board} required min="1" readOnly={!!previous}
      onChange={e => { setBoard(e.target.value); setFirst(''); setSecond('') }}/></label>
    {pairs.placeholder}
    <div className="cols entry-pairs">
      <Choice label={reverse ? 'EW' : 'NS'} pairs={pairs.data} value={first} prerequisite={needBoard}
        set={id => { setFirst(id); setSecond('') }}/>
      <Choice label={reverse ? 'NS' : 'EW'} pairs={opponents.data} value={second} set={setSecond}
        prerequisite={needBoard ?? (!first ? 'Сначала выберите пару NS.' : undefined)}/>
    </div>
    {opponents.placeholder}{meetings.placeholder}
    {fixed && <small>Оси определены сохранённой встречей.</small>}
    {tournament.status === 'FINISHED' && <p className="warning">Можно исправить только существующий результат.</p>}
    <div className="cols three">
      <label>Уровень<select value={level} onChange={e => setLevel(e.target.value)}>
        <option value="pass">Пас</option>{[1,2,3,4,5,6,7].map(n => <option key={n}>{n}</option>)}
      </select></label>
      {!pass && <>
        <label>Масть<select name="suit" defaultValue={contract?.slice(1).replace(/X/g, '') || 'NT'}>
          {suits.map(([s, symbol, name]) => <option key={s} data-suit={s} aria-label={name} value={s.toUpperCase()}>{symbol}</option>)}<option>NT</option>
        </select></label>
        <label>Контра<select name="modifier" defaultValue={contract?.match(/X+$/)?.[0] || ''}>
          <option value="">Нет</option><option>X</option><option>XX</option></select></label>
      </>}
    </div>
    {!pass && <div className="cols">
      <label>Разыгрывает<select name="declarer" defaultValue={previous?.declarer || 'N'}>
        {directions.map(s => <option key={s}>{s}</option>)}</select></label>
      <label>Результат<select name="result" key={level} defaultValue={previous?.result ?? 0}>
        {Array.from({ length: 14 }, (_,i) => i - 6 - Number(level)).map(n =>
          <option key={n} value={n}>{n === 0 ? '=' : n > 0 ? '+' + n : n}</option>)}</select></label>
      <label>Атака<select required name="leadSuit" defaultValue={lead?.[0]?.toLowerCase() || ''}>
        <option value="">Масть</option>{suits.map(([s, symbol, name]) => <option key={s} data-suit={s} aria-label={name} value={s}>{symbol}</option>)}</select></label>
      <label>Карта<select required name="leadRank" defaultValue={lead?.slice(1) || ''}>
        <option value="">Выберите</option>{['A','K','Q','J','10','9','8','7','6','5','4','3','2'].map(n => <option key={n}>{n}</option>)}</select></label>
    </div>}
  </Form>
}

function useDeleteResult() {
  const { api, ask, refresh } = useUI()
  const { tournament } = useDesk()
  return async (entry: Entry) => {
    const boardNumber = entry.board.number
    await ask({ title: 'Удалить результат сдачи № ' + boardNumber + '?', accept: 'Удалить', danger: true,
      content: <>
        <p><strong>NS</strong> · {pairName(entry.ns)}</p>
        <p><strong>EW</strong> · {pairName(entry.ew)}</p>
        <p><BridgeResult entry={entry}/> · Очки NS {entry.points}</p>
        {tournament.hasSchedule && <p className="warning">Если встреча есть в расписании, сдача исчезнет из него у обеих пар.</p>}
      </> })
    try {
      await api.request(td + '/withdrawals', 'POST', { boardNumber, playerId: entry.ns.firstPlayer.id, confirmedEntry: entry })
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        refresh()
        if (e.problem.entry) throw Error('Результат изменился. Проверьте обновлённый протокол перед удалением.')
      }
      throw e
    }
    return 'Результат удалён'
  }
}

function Withdraw() {
  const { api, ask } = useUI()
  const deleteResult = useDeleteResult()
  const { data, placeholder } = useRemote<Pair[]>(td + '/withdrawals/pairs')
  const [player, setPlayer] = useState('')
  return <Form label="Снять сдачу" disabled={!player} submit={async form => {
    const body = { boardNumber: Number(form.get('board')), playerId: player }
    await ask({ title: 'Снять сдачу № ' + body.boardNumber + '?', accept: 'Снять',
      content: 'Пара ' + pairName(data?.find(p => p.firstPlayer.id === player)) + ' · действие затронет и её соперников.' })
    try { await api.request(td + '/withdrawals', 'POST', body) }
    catch (e) {
      if (!(e instanceof ApiError) || !e.problem.entry) throw e
      return deleteResult(e.problem.entry)
    }
    return 'Сдача снята'
  }}>
    {placeholder}<Choice label="Пара" pairs={data} value={player} set={setPlayer}/><Numeric label="Сдача" name="board"/>
  </Form>
}

export function ProtocolTable({ protocol }: { protocol: Protocol }) {
  const { show, run } = useUI()
  const { tournament } = useDesk()
  const deleteResult = useDeleteResult()
  const plan = usePlanner(protocol.entries.flatMap(({ entry }) => [entry.ns, entry.ew]))
  if (!protocol.entries.length) return <p className="muted">Утверждённых записей пока нет.</p>
  const unit = scoring(protocol.countType)
  const declarer = <><span className="declarer-heading">Разыгрывающий</span><span className="short-heading">Играет</span></>
  return <Table layout="protocol" scrollLabel={'Протокол сдачи № ' + protocol.board.number}
    heads={['NS', 'EW', 'Контракт', declarer, 'Атака', 'Результат', 'Очки NS', unit, '']}>
    {protocol.entries.map(({ entry: e, points: score }) => <tr key={e.id}>
      <td className="opponents">{pairName(e.ns)}</td><td className="opponents">{pairName(e.ew)}</td>
      <ResultCells entry={e}/><td>{e.points}</td><td>{points(score)}</td>
      <td><div className="actions"><LeadButton entry={e}/>{tournament.status !== 'CREATED' && <button className="icon" aria-label="Исправить результат" title="Исправить результат"
        onClick={() => show('Исправление результата', <EntryForm number={protocol.board.number} previous={e}/>)}><Pencil/></button>}
        {activePlay(tournament) && <>
          <button className="icon warn" aria-label="Удалить результат" title="Удалить результат"
            onClick={() => run(() => deleteResult(e))}><Trash2/></button>
          <button className="icon" aria-label="Поменять оси" title="Поменять оси"
            onClick={() => run(() => plan('swap-axes', { boardNumber: protocol.board.number, firstPairId: e.ns.id, secondPairId: e.ew.id }))}>
            <ArrowLeftRight/></button>
        </>}</div></td>
    </tr>)}
  </Table>
}

function PairScores({ data }: { data: Personal }) {
  return <Table layout="protocol" heads={['Сдача', 'Ось', 'Соперники', 'Контракт', 'Атака', 'Результат', 'Очки']}>
    {data.boards.map(b => <tr key={b.entry.id}><td data-label="Сдача">{b.entry.board.number}</td><td data-label="Ось">{b.side}</td>
      <td className="opponents" data-label="Соперники">{pairName(b.opponents)}</td>
      <ResultCells entry={b.entry} personal/><td data-label="Очки">{points(b.duplicatePoints)}</td></tr>)}
  </Table>
}

function TeamScores({ report }: { report: TeamReport }) {
  return <>
    <Table heads={['Место','Команда','Очки']}>{report.standings.map(row => <tr key={row.team.id}>
      <td>{row.rank}</td><td>{row.team.name}</td><td>{row.points}</td></tr>)}</Table>
    {report.matches.map((m,i) => <details className="surface" key={i}>
      <summary>{m.home.name} — {m.away.name} · {m.homePoints} : {m.awayPoints}</summary>
      <RecordTable layout="match" heads={['Сдача','Открытая комната','Закрытая комната',m.home.name,m.away.name]}
        rows={m.boards.map(b => ({ key: b.board.number, cells: [b.board.number,
          b.openRoom && <BridgeResult entry={b.openRoom}/>, b.closedRoom && <BridgeResult entry={b.closedRoom}/>,
          b.homePoints ?? '—', b.awayPoints ?? '—'] }))}/>
    </details>)}
  </>
}

export function Results() {
  const { tournament: t, settings } = useDesk()
  const { show, api, run } = useUI()
  const [params, setParams] = useSearchParams()
  const [score, setScore] = useState(scoring(t.countType))
  const teams = settings.some(s => s.key === 'TEAMS_ENABLED' && s.value)
  const view = params.get('view') ?? 'pairs'
  const query = '?tournamentId=' + api.id + '&scoring=' + score
  const report = useRemote<Report>(['pairs','protocols'].includes(view) ? currentPath + '/results/report' + query : undefined,
    <Skeleton kind={view === 'protocols' ? 'protocols' : 'table'}/>)
  const team = useRemote<TeamReport>(view === 'teams' && teams ? currentPath + '/team-results' + query : undefined,
    <Skeleton kind="teamTable"/>)
  const pending = useRemote<Pending[]>(view === 'drafts' ? '/tournaments/' + api.id + '/confirmations?scope=tournament' : undefined,
    <Skeleton kind="drafts"/>)
  const data = report.data
  return <>
    <div className="bar"><h2>Результаты</h2>
      <div className="actions">{activePlay(t) && <button className="btn warn" onClick={() => show('Снятие сдачи', <Withdraw/>)}>Снять сдачу</button>}
        {t.status !== 'CREATED' && <button className="btn solid" onClick={() => show('Результат сдачи', <EntryForm/>)}>
          <Plus/>{t.status === 'FINISHED' ? 'Исправить' : 'Ввести результат'}</button>}</div>
    </div>
    <div className="tabs">{[['pairs', 'Пары'], ...(teams ? [['teams', 'Команды']] : []), ['protocols','Протоколы'], ['drafts','Черновики']].map(([key,label]) =>
      <button key={key} aria-pressed={key === view} onClick={() => setParams({ view: key })}>{label}</button>)}</div>
    {view !== 'drafts' && <div className="bar">
      <select aria-label="Система подсчёта" value={score} onChange={e => setScore(e.target.value)}><option>IMP</option><option>MP</option></select>
      <button className="btn" onClick={() => run(() => api.download(deskPath + '/report.html?scoring=' + score + '&team=' + (view === 'teams'), 'results'), false)}>
        <Download/>Скачать отчёт</button></div>}
    {report.placeholder}{team.placeholder}{pending.placeholder}
    {view === 'pairs' && data && (data.results.ranks.length ?
      <Table heads={['Место', 'Пара', score, 'МБ']}>{data.results.ranks.map(r => {
        const personal = data.personalResults.find(p => p.pair.id === r.pair.id)
        return <tr key={r.pair.id}><td>{r.rank}</td><td>{personal ? <button className="textbtn" onClick={() =>
          show(pairName(r.pair), <PairScores data={personal}/>)}>{pairName(r.pair)}</button> : pairName(r.pair)}</td>
          <td>{points(r.points)}</td><td>{r.masterPoints || '—'}</td></tr>
      })}</Table> : <Empty>Для зачёта пока нет результатов.</Empty>)}
    {view === 'protocols' && data && (data.protocols.length ? data.protocols.map(p =>
      <details className="surface" key={p.board.id}><summary>Сдача № {p.board.number} · записей — {p.entries.length}</summary>
        {p.board.deal || p.board.doubleDummy ? <BoardLayout protocol={p}>
          <BoardDiagram board={p.board} countType={p.countType}/><ProtocolTable protocol={p}/>
        </BoardLayout> : <ProtocolTable protocol={p}/>}</details>) : <Empty>Нет сыгранных сдач</Empty>)}
    {view === 'teams' && team.data && <TeamScores report={team.data}/>}
    {pending.data && (pending.data.length ? <RecordTable layout="drafts" heads={['Сдача','Автор','Ожидается подтверждение']}
      rows={pending.data.map(p => ({ key: p.entryId, cells: [p.boardNumber, fullName(p.submittedBy), pairName(p.confirmers)] }))}/>
      : <Empty>Нет записей, ожидающих подтверждения.</Empty>)}
  </>
}
