// Limits enforced by the upload endpoint and the recognition worker, respectively.
const maxBytes = 4 * 1024 * 1024
const maxPixels = 16_000_000
const jpeg = 'image/jpeg'

export async function prepareHandPhoto(file: File): Promise<File> {
  const supported = file.type === jpeg || file.type === 'image/png'
  if (!window.createImageBitmap && supported && file.size <= maxBytes) return file

  let image: ImageBitmap
  try {
    // Decode the camera orientation before resizing. No blob URL is needed under the site's CSP.
    image = await createImageBitmap(file)
  } catch {
    throw Error('Не удалось открыть фото. Сделайте новый снимок или выберите JPEG или PNG.')
  }
  try {
    if (supported && file.size <= maxBytes && image.width * image.height <= maxPixels) return file

    const canvas = document.createElement('canvas')
    const context = canvas.getContext('2d')
    if (!context) throw Error('Не удалось обработать фото на этом устройстве.')
    for (const longestSide of [2560, 1920, 1280]) {
      const scale = Math.min(1, longestSide / Math.max(image.width, image.height))
      canvas.width = Math.max(1, Math.round(image.width * scale))
      canvas.height = Math.max(1, Math.round(image.height * scale))
      context.fillStyle = 'white'
      context.fillRect(0, 0, canvas.width, canvas.height)
      context.imageSmoothingQuality = 'high'
      context.drawImage(image, 0, 0, canvas.width, canvas.height)
      const blob = await new Promise<Blob | null>(resolve => canvas.toBlob(resolve, jpeg, 0.92))
      if (blob && blob.size <= maxBytes) return new File([blob], 'hand.jpg', { type: jpeg })
    }
    throw Error('Не удалось сжать фото до 4 МБ. Выберите другой снимок.')
  } finally {
    image.close()
  }
}
