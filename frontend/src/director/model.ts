import type { Session } from '../api'

export const indexPath = '/director/tournaments'
export const deskPath = '/director/desk'
export const currentPath = '/tournaments/current'
export const td = currentPath + '/director'
export const states = {
  CREATED: 'Подготовка', STARTED: 'Идёт игра', PRELIMINARY_RESULTS: 'Предварительные итоги', FINISHED: 'Завершён',
}
export type Stage = keyof typeof states
export type Person = { surname: string, name: string }
export type User = Person & { id: string, username: string | null, sportCategory: number, externallyAvailable: boolean }
export type Pair = { id: string, firstPlayer: User, secondPlayer: User }
export type Team = { id: string, name: string, firstPair: Pair, secondPair: Pair }
export type Tournament = { id: string, name: string, status: Stage, countType: string }
export type Item = Tournament & { createdAt: string, directors: Person[] }
export type Index = { items: Item[] }
export type Roster = { pairs: Pair[], playersWithOutPair: User[], teams: Team[] }
export type Setting = { key: string, title: string, value: number | boolean }
export type Desk = {
  tournament: Tournament & { hasSchedule: boolean, teamMovement: boolean }
  directors: User[], roster: Roster, boards: { number: number, approved: number, pending: number }[], settings: Setting[]
}
export type Placement = { board: number, round: number, table: number, ns: string, ew: string }
export type ScheduleRow = { placement: Placement, status: 'APPROVED' | 'DRAFT' | null, withdrawn: boolean }
export type Schedule = { boards: ScheduleRow[], knownPairs: Pair[], pairs: Pair[] }
export type Entry = {
  id: string, revision: number, board: Board, ns: Pair, ew: Pair, points: number,
  contract: string, declarer: string | null, lead: string | null, result: number
}
export type Conflict = { ns: Pair, ew: Pair, entry: Entry | null }
export type Board = {
  id: number, number: number, dealer: string, vulnerable: string, deal: { hands: Record<string, string> } | null,
  doubleDummy: { tricks: Record<string, { clubs: number, diamonds: number, hearts: number, spades: number, noTrump: number }> } | null
}
export type Protocol = { board: Board, countType: string, entries: { entry: Entry, points: number }[] }
export type Rank = { pair: Pair, rank: number, points: number, masterPoints: number }
export type Personal = { pair: Pair, result: Rank, boards: { entry: Entry, side: string, opponents: Pair, duplicatePoints: number }[] }

export const fullName = (p: Person) => [p.surname, p.name].filter(Boolean).join(' ')
export const pairName = (p?: Pair | null) => p ? [p.firstPlayer, p.secondPlayer].map(u => u.surname + ' ' + u.name.slice(0, 1) + '.').join(' — ') : 'Без пары'
export const scoring = (value: string) => value === 'MP' ? 'MP' : 'IMP'
export const points = (n: number) => n.toLocaleString('ru', { maximumFractionDigits: 2 })
export const byId = (pairs: Pair[], id: string) => pairs.find(p => p.id === id)
export const title = (t: Tournament) => t.name || 'Турнир без названия'
export const activePlay = (t: Tournament) => t.status === 'STARTED' || t.status === 'PRELIMINARY_RESULTS'

interface Problem {
  code?: string, detail?: string, confirmation?: object, teams?: Team[], entry?: Entry, conflicts?: Conflict[],
  previousHand?: string, conflict?: { directions: string[] }
}

export class ApiError extends Error {
  constructor(public status: number, public problem: Problem) {
    super(problem.detail?.replace('в настройках бота', 'в настройках сервера') || (status === 403 ? 'Проверьте вход и права доступа к турниру.' :
      status === 400 ? 'Проверьте заполненные поля.' : 'Не удалось выполнить действие. Повторите попытку.'))
  }
}

export class Api {
  constructor(public session: Session, public id: string) {}
  private headers(method: string, body?: object) {
    const headers = new Headers()
    if (this.id) headers.set('X-Tournament-Id', this.id)
    if (method !== 'GET') headers.set(this.session.csrfHeader, this.session.csrfToken)
    if (body) headers.set('Content-Type', body instanceof File ? body.type : 'application/json')
    return headers
  }

  async request<T = void>(path: string, method = 'GET', body?: object, signal?: AbortSignal): Promise<T> {
    const response = await fetch('/api' + path, { method, headers: this.headers(method, body), signal, cache: 'no-store',
      body: body instanceof File ? body : JSON.stringify(body) })
    return this.read<T>(path, response)
  }

  async upload<T = void>(path: string, body: object, progress: (percent?: number) => void): Promise<T> {
    const response = await new Promise<Response>((resolve, reject) => {
      const request = new XMLHttpRequest()
      request.open('POST', '/api' + path)
      this.headers('POST', body).forEach((value, key) => request.setRequestHeader(key, value))
      request.upload.onprogress = event => progress(event.lengthComputable && event.total > 0
        ? Math.min(99, Math.floor(100 * event.loaded / event.total)) : undefined)
      request.upload.onload = () => progress(100)
      request.onload = () => resolve(new Response(request.responseText || null, { status: request.status }))
      request.onerror = request.ontimeout = request.onabort = () => reject(new TypeError('Ошибка соединения'))
      request.send(body instanceof File ? body : JSON.stringify(body))
    })
    return this.read<T>(path, response)
  }

  private async read<T>(path: string, response: Response): Promise<T> {
    if (!response.ok) {
      const problem = await response.json().catch(() => ({}))
      if (response.status === 403 && path === deskPath) {
        problem.detail = 'У вас нет прав судьи в этом турнире.'
      }
      throw new ApiError(response.status, problem)
    }
    if (response.headers.has('Content-Disposition')) return await response.blob() as T
    const text = await response.text()
    return (text ? JSON.parse(text) : undefined) as T
  }

  async download(path: string, name: string, extension = 'html') {
    const url = URL.createObjectURL(await this.request<Blob>(path))
    const link = document.createElement('a')
    link.href = url
    link.download = name + '.' + extension
    link.click()
    window.setTimeout(() => URL.revokeObjectURL(url), 30000)
  }
}
