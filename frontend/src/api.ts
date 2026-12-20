export type Channel = 'PASSWORD' | 'TELEGRAM'
export type Methods = { password: boolean, telegram: boolean }

export interface Session {
  profile: {
    id: string
    name: string
    surname: string
    sportCategory: number
    channel: Channel
    methods: Methods
  } | null
  pending: {
    id: string
    stage: 'TELEGRAM' | 'APPROVED' | 'DENIED' | 'REGISTER'
    purpose: 'LOGIN' | 'ADD_PASSWORD' | 'LINK_TELEGRAM'
    comparison: string | null
    expiresAt: string
  } | null
  telegramLink: string | null
  telegramEnabled: boolean
  passwordMinLength: number
  csrfHeader: string
  csrfToken: string
}

const root = '/api/auth'

export class AuthError extends Error {
  constructor(public status: number, message: string) { super(message) }
}

export async function session(): Promise<Session> {
  const response = await fetch(root + '/session', { cache: 'no-store' })
  if (!response.ok) throw new Error('Сервис временно недоступен.')
  return response.json()
}

async function post(current: Session, path: string, data?: object, signal?: AbortSignal) {
  const response = await fetch(root + path, {
    method: 'POST',
    signal,
    headers: {
      [current.csrfHeader]: current.csrfToken,
      'Content-Type': 'application/json',
    },
    body: data ? JSON.stringify(data) : undefined,
  })
  if (!response.ok) {
    const problem = await response.json().catch(() => null)
    throw new AuthError(response.status, problem?.message ?? 'Не удалось выполнить запрос. Попробуйте ещё раз.')
  }
  return response
}

export async function submit(current: Session, path: string, data?: object) {
  return (await post(current, path, data)).status
}

export async function lookup(current: Session, surname: string, name: string, signal: AbortSignal): Promise<Methods> {
  return (await post(current, '/methods', { surname, name }, signal)).json()
}
