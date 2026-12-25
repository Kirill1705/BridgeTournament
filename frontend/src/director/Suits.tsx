import type { Entry } from './model'

export const suits = [
  ['s', '♠', 'Пики'], ['h', '♥', 'Червы'], ['d', '♦', 'Бубны'], ['c', '♣', 'Трефы'],
] as const

export function Suit({ code }: { code: string }) {
  const suit = suits.find(([key, symbol]) => key === code.toLowerCase() || symbol === code)
  return suit ? <b className="card-suit" data-suit={suit[0]} title={suit[2]}>{suit[1]}</b> : code
}

export function Contract({ value }: { value: string }) {
  if (value.toLowerCase() === 'pass') return 'Пас'
  return <span className="bridge-result">{value[0]}<Suit code={value[1]}/>{value.slice(2)}</span>
}

function Lead({ value }: { value: string | null }) {
  return value && <span className="bridge-result"><Suit code={value[0]}/>{value.slice(1)}</span>
}

const tricks = (result: number) => result === 0 ? '=' : result > 0 ? '+' + result : result

export function ResultCells({ entry, personal = false }: { entry: Entry, personal?: boolean }) {
  const { contract, declarer, lead, result } = entry
  const pass = contract.toLowerCase() === 'pass'
  return <>
    <td data-label="Контракт"><Contract value={contract}/>{personal && declarer && ' ' + declarer}</td>
    {!personal && <td data-label="Играет">{declarer}</td>}
    <td data-label="Атака"><Lead value={lead}/></td>
    <td data-label="Результат">{!pass && tricks(result)}</td>
  </>
}

export function BridgeResult({ entry }: { entry: Entry }) {
  const { contract, declarer, result, lead } = entry
  if (contract.toLowerCase() === 'pass') return 'Пас'
  return <span className="bridge-result">
    <Contract value={contract}/> {declarer} {tricks(result)}
    {lead && <> · <Lead value={lead}/></>}
  </span>
}
