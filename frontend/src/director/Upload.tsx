import { useState } from 'react'
import { useUI } from './ui'

export function useUpload(processing: string) {
  const { api } = useUI()
  const [stage, setStage] = useState<number | 'preparing' | 'sending' | null>(null)

  async function upload<T = void>(path: string, prepare: () => object | Promise<object>): Promise<T> {
    setStage('preparing')
    try {
      const body = await prepare()
      setStage(0)
      return await api.upload<T>(path, body, percent => setStage(percent ?? 'sending'))
    } finally {
      setStage(null)
    }
  }

  const label = stage === 'preparing' ? 'Подготовка файла…' : stage === 100 ? 'Отправлено' : 'Отправка'
  const percent = typeof stage === 'number' ? stage : undefined
  const indicator = stage !== null && <div className="upload-progress">
    <div className="bar"><span>{label}</span>{percent !== undefined && <strong>{percent}%</strong>}</div>
    <progress aria-label={stage === 'preparing' ? label : 'Отправлено'} max={100} value={percent}/>
    {stage === 100 && <small role="status">{processing}</small>}
  </div>
  return { upload, indicator }
}
