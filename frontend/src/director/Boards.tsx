import { useEffect, useRef, useState, type ChangeEvent } from 'react'
import { ArrowLeft, Camera, ChevronRight, Images, Plus, Trash2, Upload } from 'lucide-react'
import { Skeleton } from '../Skeleton'
import { ApiError, currentPath, deskPath, td, type Board, type Protocol } from './model'
import { Empty, Form, Numeric, useDesk, useRemote, useUI } from './ui'
import { EntryForm, ProtocolTable } from './Results'
import { BoardDiagram, HandCards } from './BoardDiagram'
import { BoardLayout } from './OpeningLeads'
import { prepareHandPhoto } from './handPhoto'
import { useUpload } from './Upload'

const boardPath = currentPath + '/boards/'
const allDeals = td + '/boards/deals'
type Shared = { boardNumber: number, boardId: number, otherTournamentIds: string[] }
type Clearing = { linkedTournamentIds?: string[], sharedDeals?: Shared[], boardId: number, boardNumber: number }
type Job = { jobId: string, state: string, failure: string }

function NewBoard() {
  const { api } = useUI()
  const [existing, setExisting] = useState(false)
  return <>
    <div className="tabs"><button aria-pressed={!existing} onClick={() => setExisting(false)}>Создать</button>
      <button aria-pressed={existing} onClick={() => setExisting(true)}>По ID</button></div>
    <Form key={String(existing)} label="Добавить сдачу" submit={async form => {
      const n = Number(form.get('number'))
      if (existing) {
        await api.request(td + '/boards', 'POST', { boardId: n })
        return 'Сдача добавлена'
      }
      const result = await api.request<{id: number}>(deskPath + '/boards', 'POST', { number: n, pbn: form.get('pbn') })
      return 'Сдача № ' + n + ' добавлена · ID ' + result.id
    }}>
      <Numeric name="number" label={existing ? 'ID существующей сдачи' : 'Номер сдачи'}/>
      {!existing && <label>Расклад PBN<textarea name="pbn" placeholder="Необязательно" rows={4}/></label>}
    </Form>
  </>
}

function ImportPbn() {
  const { ask, busy } = useUI()
  const { upload, indicator } = useUpload('Импортируем сдачи…')
  const [pbn, setPbn] = useState('')
  const [reading, setReading] = useState(false)
  const [error, setError] = useState('')
  return <Form label="Импортировать" disabled={reading || !pbn.trim()} submit={async () => {
    await ask({ title: 'Импортировать сдачи?', content: 'Недостающие сдачи добавятся. В существующих могут обновиться расклады и минимаксы.', accept: 'Импортировать' })
    const result = await upload<{ count: number }>(td + '/boards/pbn-imports', () => ({ pbn }))
    return 'Обработано сдач — ' + result.count
  }}>
    <label>Файл PBN<input type="file" accept=".pbn,.txt" disabled={busy || reading} onChange={async e => {
      const file = e.target.files?.[0]
      if (!file) return
      setReading(true)
      setError('')
      try { setPbn(await file.text()) }
      catch { setPbn(''); setError('Не удалось прочитать файл. Выберите другой или вставьте текст.') }
      finally { setReading(false) }
    }}/></label>
    {reading && <Skeleton/>}
    {error && <p role="alert" className="problem">{error}</p>}
    <label>Содержимое<textarea rows={8} required value={pbn} disabled={busy || reading} placeholder="Выберите файл или вставьте PBN"
      onChange={e => { setPbn(e.target.value); setError('') }}/></label>
    {indicator}
  </Form>
}

function useClear() {
  const { api, ask, run } = useUI()
  return (number?: number) => run(async () => {
    const path = number ? boardPath + number + '/deal' : allDeals
    const plan = await api.request<Clearing>(path + '/clear-preview')
    const shared = plan.sharedDeals ?? [{ ...plan, otherTournamentIds: plan.linkedTournamentIds?.filter(id => id !== api.id) ?? [] }]
    await ask({ title: number ? 'Очистить сдачу № ' + number + '?' : 'Очистить все расклады турнира?', danger: true, accept: 'Очистить',
      content: <>
        <p>Расклады и минимаксы будут удалены. Записанные результаты сохранятся.</p>
        {shared.filter(s => s.otherTournamentIds.length).map(s => <div key={s.boardId} className="warning">
          Сдача № {s.boardNumber} изменится и в других турнирах
          {s.otherTournamentIds.map(id => <small key={id}>{id}</small>)}</div>)}
      </> })
    const result = await api.request<{count: number} | undefined>(path, 'DELETE', plan)
    return result ? 'Очищено сдач — ' + result.count : 'Расклад очищен'
  })
}

function Hand({ board, direction }: { board: Board, direction: string }) {
  const { api, ask, run, busy } = useUI()
  const { upload, indicator } = useUpload('Распознаём карты…')
  const [hand, setHand] = useState(board.deal?.hands[direction] || '')
  const [reset, setReset] = useState(false)
  const [photo, setPhoto] = useState(false)
  const camera = useRef<HTMLInputElement>(null)
  const gallery = useRef<HTMLInputElement>(null)
  const path = boardPath + board.number + '/deal/hands/' + direction
  const query = '?tournamentId=' + api.id
  function recognize(event: ChangeEvent<HTMLInputElement>) {
    const file = event.currentTarget.files?.[0]
    if (!file) return
    event.currentTarget.value = ''
    run(async () => {
      const result = await upload<{ hand: string }>(path + '/recognition' + query, () => prepareHandPhoto(file))
      setHand(result.hand)
      setPhoto(true)
    }, false)
  }

  async function save(confirmedPreviousHand?: string): Promise<string> {
    const body = { hand: hand.trim(), confirmedPreviousHand }
    try {
      const result = await api.request<{ restoredFourthHand: boolean }>(path + query, 'PUT', body)
      return result.restoredFourthHand ? 'Рука записана, четвёртая рука восстановлена' : 'Рука записана'
    } catch (e) {
      if (!(e instanceof ApiError)) throw e
      const { previousHand, conflict } = e.problem
      if (previousHand && !confirmedPreviousHand) {
        await ask({ title: 'Заменить руку ' + direction + '?', content: <div className="cols">
          <div>Было<HandCards hand={previousHand}/></div><div>Станет<HandCards hand={hand}/></div>
        </div>, accept: 'Заменить' })
        return save(previousHand)
      }
      if (!conflict) throw e
      await ask({ title: 'В руках есть одинаковые карты', danger: true, accept: 'Удалить и записать',
        content: reset ? 'Все остальные руки и минимакс будут удалены.' :
          'Будут удалены минимакс и конфликтующие руки — ' + conflict.directions.join(', ') + '.' })
      await api.request(path + '/resolution' + query, 'POST', { ...body, confirmation: {
        conflict, resolution: reset ? 'CLEAR_ALL' : 'CLEAR_CONFLICTS',
      } })
      return 'Конфликт разрешён'
    }
  }
  return <Form label="Сохранить руку" submit={() => save()}>
    <label>Карты в формате PBN<input value={hand} disabled={busy} onChange={e => setHand(e.target.value)} required placeholder="AKQJ.T98.765.432"/></label>
    {hand.trim() && (hand.split('.').length > 4 ? <small className="choice-hint">Укажите четыре масти через точку.</small>
      : <div className="hand-preview" aria-live="polite"><HandCards hand={hand}/></div>)}
    <small>Пики, червы, бубны, трефы. Разделитель — точка, десятка — T.</small>
    <div className="hand-photo" role="group" aria-label="Распознать по фото">
      <strong>Распознать по фото</strong>
      <input hidden ref={camera} type="file" accept="image/*" capture="environment" disabled={busy} onChange={recognize}/>
      <input hidden ref={gallery} type="file" accept="image/*" disabled={busy} onChange={recognize}/>
      <button type="button" className="btn camera" disabled={busy} onClick={() => camera.current?.click()}>
        <Camera/>Сделать фото
      </button>
      <button type="button" className="btn" disabled={busy} onClick={() => gallery.current?.click()}>
        <Images/><span className="gallery-label">Из галереи</span><span className="file-label">Загрузить фото</span>
      </button>
    </div>
    {indicator}
    {photo && !indicator && <p className="warning">Проверьте распознанные карты перед сохранением.</p>}
    <label className="check"><input type="checkbox" checked={reset} onChange={e => setReset(e.target.checked)}/>
      При конфликте очистить все остальные руки</label>
  </Form>
}

function Deal({ board }: { board: Board }) {
  const { api, run, show, busy } = useUI()
  const { tournament, settings } = useDesk()
  const clear = useClear()
  const count = Object.keys(board.deal?.hands || {}).length
  const query = '?tournamentId=' + api.id
  const base = boardPath + board.number
  const diagnostic = useRemote<{differentOpponents: boolean}>(settings.some(s => s.key === 'TEAMS_ENABLED' && s.value)
    ? '/tournaments/' + api.id + '/boards/' + board.number + '/team-diagnostics' : undefined)
  async function calculate() {
    let job = await api.request<Job>(base + '/minimax' + query, 'POST')
    for (let i = 0; i < 60 && job.state === 'PENDING'; i++) {
      await new Promise(resolve => window.setTimeout(resolve, 750))
      job = await api.request<Job>(deskPath + '/minimax/' + job.jobId)
    }
    if (job.state === 'FAILED') throw Error(job.failure || 'Расчёт недоступен.')
    return job.state === 'COMPLETED' ? 'Минимакс рассчитан' : 'Расчёт ещё идёт. Результат появится автоматически.'
  }
  return <BoardDiagram board={board} countType={tournament.countType} locked={tournament.status === 'FINISHED'}
    onHand={dir => show('Рука ' + dir + ' · сдача № ' + board.number, <Hand board={board} direction={dir}/>)}>
    {(count > 0 || board.doubleDummy) && <div className="actions">
      {count === 3 && <button className="btn" onClick={() => run(async () => {
        await api.request(base + '/deal/restore' + query, 'POST')
        return 'Четвёртая рука восстановлена'
      })}>Восстановить руку</button>}
      {count === 4 && <button className="btn" disabled={busy} onClick={() => run(calculate)}>
        {busy ? 'Выполняется…' : board.doubleDummy ? 'Пересчитать минимакс' : 'Рассчитать минимакс'}
      </button>}
      {tournament.status !== 'FINISHED' && <button className="textbtn warn" onClick={() => clear(board.number)}>Очистить расклад</button>}
    </div>}
    {diagnostic.data?.differentOpponents && <p className="warning">Пары команды играли с разными соперниками.</p>}
  </BoardDiagram>
}

function BoardDetail({ number, back }: { number: number, back: () => void }) {
  const { api, version, show } = useUI()
  const { tournament } = useDesk()
  const [ack, setAck] = useState<object>()
  const [warning, setWarning] = useState<object>()
  const [data, setData] = useState<Protocol>()
  const [error, setError] = useState('')
  useEffect(() => {
    const controller = new AbortController()
    setWarning(undefined)
    setError('')
    api.request<Protocol>(boardPath + number + '/protocol', ack ? 'POST' : 'GET', ack, controller.signal).then(p => {
      if (!controller.signal.aborted) setData(p)
    }).catch(e => {
      if (controller.signal.aborted) return
      setData(undefined)
      if (e instanceof ApiError && e.problem.code === 'unplayed-board') setWarning(e.problem.confirmation)
      else setError(e.message)
    })
    return () => controller.abort()
  }, [number, api, version, ack])
  return <>
    <div className="bar"><button className="actions textbtn" onClick={back}><ArrowLeft/>Все сдачи</button>
      <h2>Сдача № {number}</h2></div>
    {!data && !warning && !error && <Skeleton kind="board"/>}
    {warning && <div className="surface"><p>Вы ещё не играли эту сдачу. Показать расклад и протокол?</p>
      <button className="btn" onClick={() => setAck(warning)}>Показать</button></div>}
    {error && <p className="problem">{error}</p>}
    {data && <BoardLayout protocol={data}>
      <Deal board={data.board}/>
      <div className="board-results">
        <div className="bar"><h2>Протокол</h2>{tournament.status !== 'CREATED' && tournament.status !== 'FINISHED' &&
          <button className="btn solid" onClick={() => show('Результат сдачи', <EntryForm number={number}/>)}><Plus/>Ввести результат</button>}</div>
        <ProtocolTable protocol={data}/>
      </div>
    </BoardLayout>}
  </>
}

export function Boards() {
  const { show } = useUI()
  const { boards, tournament } = useDesk()
  const clear = useClear()
  const [selected, setSelected] = useState<number>()
  const [query, setQuery] = useState('')
  const filtered = boards.filter(b => String(b.number).includes(query.trim()))
  if (selected) return <BoardDetail number={selected} back={() => setSelected(undefined)}/>
  return <>
    <div className="bar"><h2>Сдачи</h2><div className="actions">
      <button className="btn" onClick={() => show('Импорт PBN', <ImportPbn/>)}><Upload/>Импорт PBN</button>
      <button className="btn solid" onClick={() => show('Добавление сдачи', <NewBoard/>)}><Plus/>Добавить сдачу</button>
    </div></div>
    {boards.length ? <>
      <input type="search" value={query} onChange={e => setQuery(e.target.value)} aria-label="Номер сдачи" placeholder="Номер сдачи"/>
      {!filtered.length && <Empty>Сдача не найдена</Empty>}
      <div className="board-grid">{filtered.map(b =>
        <button key={b.number} onClick={() => setSelected(b.number)}><strong>№ {b.number}</strong>
          <small>Записей — {b.approved}</small><ChevronRight/></button>)}</div>
      {tournament.status !== 'FINISHED' && <button className="btn warn" onClick={() => clear()}><Trash2/>Очистить все расклады</button>}
    </> : <Empty>Сдачи появятся после добавления или ввода результатов.</Empty>}
  </>
}
