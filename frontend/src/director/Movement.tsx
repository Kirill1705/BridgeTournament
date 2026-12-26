import { useState } from 'react'
import { Link } from 'react-router-dom'
import { ArrowLeftRight, ChevronRight, Download, LayoutGrid, Plus, Trash2, Users } from 'lucide-react'
import { Skeleton } from '../Skeleton'
import { byId, pairName, td, deskPath, type Pair, type Placement, type Schedule, type ScheduleRow } from './model'
import { TemplateUpload } from './TemplateCatalog'
import { Empty, Form, Numeric, PairSelect, RecordTable, useDesk, useRemote, useUI } from './ui'

const schedulePath = td + '/schedule'
type Template = { id: string, label: string }
type PersonalTemplate = { id: string, type: string, description?: string, pairsCount: number, roundsCount: number }
type Preview = {
  clearAll: boolean, removedDrafts: number,
  edit: { additions: Placement[], conflicts: ScheduleRow[], allRemovals: ScheduleRow[], skipped: number, repeatedOpponents: boolean }
}
type PairSwap = { first: Pair, second: Pair, after: Placement[], unchanged: number, warnings: string[] }
type Axes = { planned: ScheduleRow | null, recorded: ScheduleRow | null }
type Round = { round: number, opponents?: Pair, pairSide: string, table: number, boards: number[] }

function Plan({ slots, pairs }: { slots: Placement[], pairs: Pair[] }) {
  return <RecordTable layout="schedule" heads={['Сдача', 'Тур', 'Стол', 'NS', 'EW']} rows={slots.map((p, i) => ({
    key: i, cells: [p.board, p.round || '—', p.round ? p.table + 1 : '—', pairName(byId(pairs, p.ns)), pairName(byId(pairs, p.ew))],
  }))}/>
}

export function usePlanner(pairs: Pair[]) {
  const { api, ask } = useUI()
  return async (operation: string, values: object = {}) => {
    const path = schedulePath + '/' + operation
    const input = { ...values, tournamentId: api.id }
    const confirmation = await api.request<Preview | Axes | PairSwap>(path, 'POST', input)
    if ('after' in confirmation) {
      const { first, second, after, unchanged, warnings } = confirmation
      await ask({ title: 'Поменять пары местами?', accept: 'Поменять пары', danger: !!warnings.length, content: <>
        <p><b>{pairName(first)}</b> ⇄ <b>{pairName(second)}</b></p>
        <p>Изменится назначений — {after.length}. Сохранится результатов и черновиков — {unchanged}.</p>
        {warnings.map(text => <p className="warning" key={text}>{text}</p>)}
        <h3>Новая рассадка</h3>
        <Plan slots={after} pairs={pairs}/>
      </> })
    } else if ('edit' in confirmation) {
      const { edit, clearAll, removedDrafts } = confirmation
      const removals = clearAll ? edit.allRemovals : edit.conflicts
      await ask({ title: 'Проверка расписания', accept: 'Применить изменения', danger: !!removals.length,
        content: <>
          <p>Добавится назначений — {edit.additions.length}. Удалится — {removals.length}.</p>
          {!!edit.skipped && <p className="warning">Пропущено из-за сыгранных встреч — {edit.skipped}.</p>}
          {edit.repeatedOpponents && <p className="warning">Некоторые соперники встретятся повторно.</p>}
          {!!removedDrafts && <p className="warning">Будут удалены черновики — {removedDrafts}.</p>}
          {!!removals.length && <><h3>Удаление</h3><Plan slots={removals.map(r => r.placement)} pairs={pairs}/></>}
          {!!edit.additions.length && <><h3>Добавление</h3><Plan slots={edit.additions} pairs={pairs}/></>}
        </> })
    } else {
      const slot = (confirmation.planned || confirmation.recorded)!.placement
      await ask({ title: 'Поменять оси в сдаче № ' + slot.board + '?', accept: 'Поменять оси',
        content: <><p>NS — {pairName(byId(pairs, slot.ew))}</p><p>EW — {pairName(byId(pairs, slot.ns))}</p>
          {confirmation.planned && <p>Изменится назначение в расписании.</p>}
          {confirmation.recorded && <p className="warning">Изменится утверждённый результат.</p>}</> })
    }
    await api.request(path, 'POST', { ...input, confirmation })
    return 'Движение обновлено'
  }
}

function ClearOption() {
  return <label className="check"><input type="checkbox" name="clearAll"/>При конфликте удалить все несыгранные назначения</label>
}

function PersonalTemplates() {
  const { api, run } = useUI()
  const path = deskPath + '/templates'
  const { data, placeholder } = useRemote<PersonalTemplate[]>(path, <Skeleton kind="choices"/>)
  return <>
    <TemplateUpload path={path}/>
    <small>Для применения к турниру выберите «Добавить» → «По шаблону» и введите количество сдач.</small>
    {placeholder}
    {data?.map(t => <div key={t.id} className="bar">
      <div><b>{t.description || (t.type === 'howell' ? 'Хауэлл' : 'Командное круговое')}</b>
        <small>Пар — {t.pairsCount} · туров — {t.roundsCount}</small></div>
      <div className="actions">{['html','json'].map(ext => <button key={ext} className="btn"
        onClick={() => run(() => api.download(path + '/' + t.id + '/' + ext, 'movement', ext), false)}>
        <Download/>{ext.toUpperCase()}</button>)}</div>
    </div>)}
  </>
}

function Templates({ pairs }: { pairs: Pair[] }) {
  const { api } = useUI()
  const plan = usePlanner(pairs)
  const [count, setCount] = useState('')
  const { data, placeholder } = useRemote<Template[]>(Number.isInteger(+count) && +count > 0
    ? schedulePath + '/templates?tournamentId=' + api.id + '&boardCount=' + Number(count) : undefined, <Skeleton kind="choices"/>)
  return <Form label="Проверить план" disabled={!data?.length} submit={form => plan('template', {
    boardCount: Number(count), templateId: form.get('template'), clearAll: form.has('clearAll'),
  })}>
    <label>Количество сдач<input type="number" min="1" value={count} onChange={e => setCount(e.target.value)} required/></label>
    {placeholder}
    {data && (!data.length ? <p>Для этого состава и числа сдач нет подходящих шаблонов.</p> :
      <div className="options">{data.map(t => <label key={t.id} className="check">
        <input type="radio" name="template" value={t.id} required/>
        <span>{t.label}</span>
      </label>)}</div>)}
    <ClearOption/>
  </Form>
}

function Meeting({ schedule }: { schedule: Schedule }) {
  const plan = usePlanner(schedule.knownPairs)
  const [first, setFirst] = useState('')
  return <Form label="Проверить назначение" submit={form => plan('meetings', {
    boardNumber: Number(form.get('board')), roundNumber: Number(form.get('round')) || null, tableNumber: Number(form.get('table')),
    nsPairId: first, ewPairId: form.get('ew'), clearAll: form.has('clearAll'),
  })}>
    <div className="cols"><Numeric name="board" label="Сдача"/><Numeric name="table" label="Стол" value={1}/></div>
    <Numeric name="round" label="Тур" optional/>
    <PairSelect label="Север — Юг (NS)" name="ns" pairs={schedule.pairs} value={first} set={setFirst}/>
    <PairSelect key={first} label="Восток — Запад (EW)" name="ew" pairs={schedule.pairs} except={first}/>
    <ClearOption/>
  </Form>
}

function SwapPairs({ schedule }: { schedule: Schedule }) {
  const plan = usePlanner(schedule.knownPairs)
  const [first, setFirst] = useState('')
  return <Form label="Проверить обмен" submit={form => plan('swap-pairs', {
    firstPairId: first, secondPairId: form.get('second'),
  })}>
    <p>Пары обменяются местами во всех сдачах без результата или черновика, в том числе в начатых встречах.</p>
    <PairSelect label="Первая пара" name="first" pairs={schedule.pairs} value={first} set={setFirst}/>
    <PairSelect key={first} label="Вторая пара" name="second" pairs={schedule.pairs} except={first}/>
  </Form>
}

function AddMovement({ schedule }: { schedule: Schedule }) {
  const { show, api, close } = useUI()
  if (schedule.pairs.length < 2) return <>
    <p>Сначала все участники должны присоединиться к турниру. Для движения нужны хотя бы две пары.</p>
    <Link className="btn solid" to={'/director/' + api.id + '/participants'} onClick={close}>К участникам<ChevronRight/></Link>
  </>
  return <div className="options movement-options">
    <button onClick={() => show('Планирование движения', <Templates pairs={schedule.knownPairs}/>)}>
      <LayoutGrid/><span><b>По шаблону</b><small>Составить расписание на несколько сдач</small></span><ChevronRight/>
    </button>
    <button onClick={() => show('Новая встреча', <Meeting schedule={schedule}/>)}>
      <Users/><span><b>Отдельная встреча</b><small>Выбрать две пары, сдачу, тур и стол</small></span><ChevronRight/>
    </button>
  </div>
}

function MovementCard({ pairs }: { pairs: Pair[] }) {
  const [choice, setChoice] = useState('')
  const pair = byId(pairs, choice)
  const { data, placeholder } = useRemote<Round[]>(pair && td + '/players/' + pair.firstPlayer.id + '/movement', <Skeleton kind="table"/>)
  return <>
    <PairSelect label="Пара" name="pair" pairs={pairs} value={choice} set={setChoice}/>
    {placeholder}
    {data && (data.length ? <RecordTable layout="schedule" heads={['Тур', 'Стол', 'Ось', 'Соперники', 'Сдачи']}
      rows={data.map((r, i) => ({ key: i, cells: [r.round, r.opponents ? r.table + 1 : '—', r.pairSide,
        r.opponents ? pairName(r.opponents) : 'Отдых', r.boards.join(', ')] }))}/> :
      <Empty>Для этой пары нет назначений</Empty>)}
  </>
}

export function Movement() {
  const { data, placeholder } = useRemote<Schedule>(schedulePath, <Skeleton kind="movement"/>)
  const { tournament } = useDesk()
  const { show, run, api } = useUI()
  const plan = usePlanner(data?.knownPairs || [])
  const [ns, setNs] = useState('')
  const [ew, setEw] = useState('')
  const [board, setBoard] = useState('')
  if (!data) return placeholder
  const edit = tournament.status !== 'FINISHED'
  const filtered = data.boards.filter(({ placement: p }) => (!board || +board === p.board) && (!ns || ns === p.ns) && (!ew || ew === p.ew))
    .sort((a,b) => a.placement.round - b.placement.round || a.placement.table - b.placement.table || a.placement.board - b.placement.board)
  return <>
    <div className="bar"><h2>Движение</h2><button className="btn" onClick={() => run(() =>
      api.download(deskPath + '/movement.html', 'movement'), false)}><Download/>Скачать HTML</button></div>
    <div className="actions">
      {edit && <button className="btn solid" onClick={() => show('Добавить в расписание', <AddMovement schedule={data}/>)}><Plus/>Добавить</button>}
      {edit && data.pairs.length >= 2 && data.boards.some(row => row.placement.round > 0 && !row.status) &&
        <button className="btn" onClick={() => show('Обмен местами в расписании', <SwapPairs schedule={data}/>)}><ArrowLeftRight/>Поменять пары</button>}
      <button className="btn" onClick={() => show('Карточка движения', <MovementCard pairs={data.knownPairs}/>)}>Карточка пары</button>
      <button className="btn" onClick={() => show('Мои шаблоны', <PersonalTemplates/>)}>Мои шаблоны</button>
      {edit && tournament.hasSchedule && <button className="btn warn" onClick={() => run(() => plan('clear'))}>Удалить движение</button>}
    </div>
    {data.boards.length > 0 && <div className="surface lineup">
      <PairSelect label="NS" name="ns" optional pairs={data.knownPairs} set={setNs} value={ns}/>
      <PairSelect label="EW" name="ew" optional pairs={data.knownPairs} set={setEw} value={ew}/>
      <label>Сдача<input type="number" value={board} onChange={e => setBoard(e.target.value)} min="1" placeholder="Все"/></label>
    </div>}
    {!filtered.length ? <Empty>{data.boards.length ? 'Таких встреч нет.' : 'Пока нет назначений и сыгранных встреч.'}</Empty> :
      <RecordTable layout="schedule" heads={['Тур', 'Стол', 'Сдача', 'NS', 'EW', 'Состояние', ...(edit ? [''] : [])]}
        rows={filtered.map(({ placement: p, status, withdrawn }, i) => {
          const state = withdrawn ? 'Снята' : status === 'APPROVED' ? 'Сыграна' : status === 'DRAFT' ? 'Черновик' : 'Назначена'
          const actions = <div className="actions">
            {status !== 'DRAFT' && <button className="icon" title="Поменять оси" aria-label="Поменять оси" onClick={() =>
              run(() => plan('swap-axes', { boardNumber: p.board, firstPairId: p.ns, secondPairId: p.ew }))}><ArrowLeftRight/></button>}
            {p.round > 0 && status !== 'APPROVED' && <button className="icon warn" title="Удалить встречу" aria-label="Удалить встречу" onClick={() =>
              run(() => plan('meetings/removal', { boardNumber: p.board, nsPairId: p.ns, ewPairId: p.ew }))}><Trash2/></button>}
          </div>
          return { key: i, cells: [p.round || '—', p.round ? p.table + 1 : '—', p.board,
            pairName(byId(data.knownPairs, p.ns)), pairName(byId(data.knownPairs, p.ew)), state, ...(edit ? [actions] : [])] }
        })}/>}
  </>
}
