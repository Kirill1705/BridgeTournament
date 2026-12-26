import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { ArrowLeftRight, Plus, Search, Trash2, UserPlus, X } from 'lucide-react'
import { Skeleton } from '../Skeleton'
import { ApiError, deskPath, fullName, pairName, td, type Pair, type Placement, type Team, type User } from './model'
import { Empty, Form, PairSelect, SearchBox, useDesk, useRemote, useUI } from './ui'

function ProfilePicker({ field, label, canCreate = false }: { field: string, label: string, canCreate?: boolean }) {
  const [query, setQuery] = useState('')
  const [term, setTerm] = useState('')
  const [newPlayer, setNewPlayer] = useState(false)
  const [choice, setChoice] = useState<User>()
  useEffect(() => {
    const handle = window.setTimeout(() => setTerm(query.trim()), 180)
    return () => window.clearTimeout(handle)
  }, [query])
  const search = term && term !== '@' && term === query.trim() && !choice && !newPlayer
  const { data, placeholder } = useRemote<{ items: User[], more: boolean }>(
    search ? deskPath + '/profiles?prefix=' + encodeURIComponent(term) : undefined, <Skeleton kind="choices"/>)

  return <div className="picker">
    <div className="bar"><strong>{label}</strong>
      {canCreate && !choice && <button className="textbtn" type="button" onClick={() => setNewPlayer(!newPlayer)}>
        {newPlayer ? 'Найти игрока' : 'Создать профиль'}</button>}</div>
    {newPlayer ? <>
      <div className="cols">
        <label>Фамилия<input name={field + 'Surname'} required maxLength={30}/></label>
        <label>Имя<input name={field + 'Name'} required maxLength={30}/></label>
      </div>
      <label>Разряд<input name={field + 'Rating'} type="number" step="0.1" min="-5" max="5" placeholder="Необязательно"/></label>
      <small>Профиль будет виден только в этом турнире.</small>
    </> : choice ? <div className="bar picked">
      <input type="hidden" name={field} value={choice.id}/>{fullName(choice)}
      <button className="icon" type="button" aria-label="Сменить игрока" onClick={() => setChoice(undefined)}><X/></button>
    </div> : <>
      <div className="searchbox"><Search/><input placeholder="Начните вводить фамилию или @username" aria-label={label} autoComplete="off"
        value={query} onChange={e => setQuery(e.target.value)}/></div>
      {placeholder}
      {data && <div className="options">{data.items.length ? data.items.map(u => <button key={u.id} type="button" onClick={() => setChoice(u)}>
        <b>{fullName(u)}</b><small>{u.username ? '@' + u.username : !u.externallyAvailable ? 'В этом турнире' : 'Игрок'} · разряд {u.sportCategory ?? '—'}</small>
      </button>) : <small>Никого не нашли. Проверьте фамилию или @username.</small>}</div>}
      {data?.more && <small>Показаны первые {data.items.length}. Уточните запрос.</small>}
    </>}
  </div>
}

function member(form: FormData, key: string) {
  const playerId = form.get(key)
  if (playerId) return { playerId }
  const name = form.get(key + 'Name')
  if (!name) throw Error('Выберите обоих игроков из списка или создайте им профили.')
  return { profile: { name, surname: form.get(key + 'Surname'), sportCategory: Number(form.get(key + 'Rating') || 5) } }
}

function AddPair() {
  const { api } = useUI()
  return <Form label="Записать пару" submit={async form => {
    const result = await api.request<{ restoredBindings: number } | undefined>(td + '/pairs/with-registration', 'POST', {
      tournamentId: api.id, first: member(form, 'first'), second: member(form, 'second'),
    })
    if (!result) return 'Пара записана'
    if (result.restoredBindings === 0) return 'Пара уже записана. У игроков нет привязанного Telegram.'
    return result.restoredBindings === 2 ? 'Турнир выбран в Telegram у обоих игроков' : 'Турнир выбран у игрока с Telegram'
  }}>
    <small>Чтобы восстановить привязку в Telegram, выберите обоих игроков уже записанной пары.</small>
    <ProfilePicker field="first" label="Первый игрок" canCreate/>
    <ProfilePicker field="second" label="Второй игрок" canCreate/>
  </Form>
}

function AddUser({ replace }: { replace?: User }) {
  const { api } = useUI()
  return <Form label={replace ? 'Заменить игрока' : 'Добавить судью'} submit={async form => {
    const userId = form.get('user')
    if (!userId) throw Error('Выберите человека из результатов поиска.')
    const path = replace ? '/players/' + replace.id + '/replacement' : '/directors'
    const body = replace ? { userId } : { userId, invite: form.has('invite') }
    await api.request(td + path, replace ? 'PUT' : 'POST', body)
    return replace ? 'Игрок заменён' : 'Судья добавлен'
  }}>
    {replace && <p>Вместо {fullName(replace)}. Пара и результаты сохранятся.</p>}
    <ProfilePicker label={replace ? 'Новый участник' : 'Судья'} field="user"/>
    {!replace && <label className="check"><input type="checkbox" name="invite" defaultChecked/>
      Предложить судье переключиться на этот турнир в Telegram, если аккаунт привязан</label>}
  </Form>
}

export function Participants() {
  const { show, api, ask, run } = useUI()
  const { roster, directors, tournament } = useDesk()
  const [query, setQuery] = useState('')
  const edit = tournament.status !== 'FINISHED'
  const matches = (u: User) => fullName(u).toLowerCase().includes(query.trim().toLowerCase())
  const pairs = roster.pairs.filter(p => matches(p.firstPlayer) || matches(p.secondPlayer))
  const singles = roster.playersWithOutPair.filter(matches)

  async function remove(user: User) {
    const path = td + '/players/' + user.id
    const plan = await api.request<{ pair: Pair | null, unplayed: Placement[] }>(path + '/removal')
    await ask({ title: plan.pair ? 'Удалить пару?' : 'Удалить игрока?', danger: true, accept: 'Удалить',
      content: <><p>{plan.pair ? pairName(plan.pair) : fullName(user)}</p>
        <p>Сохранённые результаты и черновики останутся.</p>
        {!!plan.unplayed.length && <div className="warning">Удалятся назначения
          {plan.unplayed.map((p, i) => <div key={i}>Тур {p.round}, стол {p.table + 1}, сдача {p.board}</div>)}</div>}</> })
    await api.request(path, 'DELETE', plan)
    return 'Состав обновлён'
  }
  function participant(u: User) {
    return <div className="person">
      <div className="person-name"><b>{fullName(u)}</b>
        {edit && <button className="icon" title={'Заменить ' + fullName(u)} aria-label={'Заменить ' + fullName(u)}
          onClick={() => show('Замена игрока', <AddUser replace={u}/>)}><ArrowLeftRight/></button>}
      </div>
      <small>Разряд {u.sportCategory ?? '—'}
        {u.username && ' · @' + u.username}{!u.externallyAvailable && ' · Локальный профиль'}</small>
    </div>
  }
  function removeButton(user: User, label: string) {
    return edit && <button className="icon warn" title={label} aria-label={label} onClick={() => run(() => remove(user))}><Trash2/></button>
  }
  return <>
    <div className="bar"><h2>Участники</h2>{edit &&
      <button className="btn solid" onClick={() => show('Новая пара', <AddPair/>)}><Plus/>Записать пару</button>}</div>
    <SearchBox label="Найти участника" value={query} set={setQuery}/>
    {singles.map(u => <div className="surface" key={u.id}><div className="bar"><strong>Без пары</strong>{removeButton(u, 'Удалить игрока')}</div>{participant(u)}</div>)}
    {!pairs.length && !singles.length && <Empty>{query ? 'Никого не найдено' : 'Участников пока нет'}</Empty>}
    {!!pairs.length && <div className="surface rows">{pairs.map(p => <div key={p.id} className="pair-row">
      {participant(p.firstPlayer)}{participant(p.secondPlayer)}{removeButton(p.firstPlayer, 'Удалить пару')}
    </div>)}</div>}
    <div className="bar"><h2>Судьи</h2>{edit && <button className="btn" onClick={() => show('Добавить судью', <AddUser/>)}>
      <UserPlus/>Добавить судью</button>}</div>
    <div className="surface rows">{directors.map(d => <div className="bar" key={d.id}><b>{fullName(d)}</b>
      {d.id === api.session.profile!.id ? <span className="active-tag">Вы</span> : d.username && '@' + d.username}</div>)}</div>
  </>
}

function AddTeam() {
  const { api, ask } = useUI()
  const { roster } = useDesk()
  const [first, setFirst] = useState('')
  return <Form label="Записать команду" submit={async form => {
    const body = { tournamentId: api.id, name: form.get('name'), firstPairId: first, secondPairId: form.get('second') }
    const path = td + '/teams'
    try { await api.request(path, 'POST', body) }
    catch (e) {
      if (!(e instanceof ApiError) || !e.problem.teams) throw e
      const teams = e.problem.teams
      await ask({ title: 'Распустить прежние команды?', accept: 'Распустить и записать', danger: true,
        content: teams.map(t => <p key={t.id}>{t.name} · {pairName(t.firstPair)}, {pairName(t.secondPair)}</p>) })
      await api.request(path, 'POST', { ...body, confirmedTeamIds: teams.map(t => t.id) })
    }
    return 'Команда записана'
  }}>
    <label>Название команды<input name="name" required/></label>
    <PairSelect label="Первая пара" name="first" pairs={roster.pairs} value={first} set={setFirst}/>
    <PairSelect key={first} label="Вторая пара" name="second" pairs={roster.pairs} except={first}/>
  </Form>
}

export function Teams() {
  const { roster, tournament, settings } = useDesk()
  const { show, api, ask, run } = useUI()
  const edit = tournament.status !== 'FINISHED'
  const enabled = settings.some(s => s.key === 'TEAMS_ENABLED' && s.value)
  async function dissolve(t: Team) {
    await ask({ title: 'Распустить команду «' + t.name + '»?', accept: 'Распустить', danger: true,
      content: 'Обе пары останутся в турнире.' })
    await api.request(td + '/teams/' + t.id + '?tournamentId=' + api.id, 'DELETE')
    return 'Команда распущена'
  }
  return <>
    <div className="bar"><h2>Команды</h2>{(enabled || tournament.teamMovement) && <button className="btn solid" disabled={roster.pairs.length < 2}
      onClick={() => show('Новая команда', <AddTeam/>)}><Plus/>Записать команду</button>}</div>
    {!enabled && <p className="warning">Для командного зачёта включите поддержку команд в <Link className="textbtn" to={'/director/' + api.id + '/settings'}>настройках</Link>.</p>}
    {tournament.teamMovement && edit && <p className="warning">Командное движение уже запланировано. Изменения могут повлиять на зачёт. Проверьте расписание.</p>}
    {!edit && enabled && <p className="warning">Турнир завершён. Можно записать команду или поменять её состав с пересчётом зачёта. Отдельный роспуск закрыт.</p>}
    {!roster.teams.length && <Empty>{edit && roster.pairs.length < 2 ? 'Для команды нужны две пары.' : 'Команд пока нет.'}</Empty>}
    {roster.teams.map(t => <div key={t.id} className="surface">
      <div className="bar"><h3>{t.name}</h3>{edit && (enabled || tournament.teamMovement) && <button className="textbtn warn" onClick={() => run(() => dissolve(t))}>Распустить</button>}</div>
      <p>{pairName(t.firstPair)}</p><p>{pairName(t.secondPair)}</p>
    </div>)}
  </>
}
