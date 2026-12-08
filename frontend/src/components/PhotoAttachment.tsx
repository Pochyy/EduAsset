import { useEffect, useState, type ChangeEvent } from 'react'
import { Check, Upload, X } from 'lucide-react'

/** The photo types the server stores (SupabaseStorageService), and its 10 MB upload limit. */
const ACCEPTED_TYPES = ['image/jpeg', 'image/png', 'image/webp']
const MAX_BYTES = 10 * 1024 * 1024

export interface PhotoValue {
  name: string
  previewUrl: string | null
  /** The picked file, uploaded with the form. */
  file?: File
}

interface PhotoAttachmentProps {
  id: string
  label: string
  value: PhotoValue | null
  onChange: (value: PhotoValue | null) => void
  required?: boolean
  error?: string
}

export function PhotoAttachment({
  id,
  label,
  value,
  onChange,
  required = false,
  error,
}: PhotoAttachmentProps) {
  const [rejected, setRejected] = useState<string | null>(null)

  useEffect(() => {
    return () => {
      if (value?.previewUrl) URL.revokeObjectURL(value.previewUrl)
    }
  }, [value])

  function choose(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return
    if (!ACCEPTED_TYPES.includes(file.type)) {
      setRejected(`${file.name} can’t be used. Choose a JPEG, PNG or WebP photo.`)
      return
    }
    if (file.size > MAX_BYTES) {
      setRejected(`${file.name} is larger than 10 MB. Choose a smaller photo.`)
      return
    }
    setRejected(null)
    onChange({ name: file.name, previewUrl: URL.createObjectURL(file), file })
  }

  return (
    <div className="flex flex-col gap-1.5">
      <span className="text-xs font-medium text-muted">
        {label}
        {required ? ' (required)' : ''}
      </span>
      <div className="flex flex-wrap items-center gap-2">
        <label
          htmlFor={id}
          className="inline-flex min-h-11 cursor-pointer items-center gap-2.5 rounded-control border border-dashed border-rust bg-surface px-4 text-sm font-semibold text-rust transition-colors hover:bg-butter-soft focus-within:ring-2 focus-within:ring-rust/50"
        >
          <input
            id={id}
            type="file"
            accept={ACCEPTED_TYPES.join(',')}
            onChange={choose}
            className="sr-only"
          />
          {value?.previewUrl ? (
            <img
              src={value.previewUrl}
              alt=""
              className="h-8 w-8 rounded object-cover"
            />
          ) : value ? (
            <Check className="h-5 w-5" aria-hidden="true" />
          ) : (
            <Upload className="h-5 w-5" aria-hidden="true" />
          )}
          {value ? 'Replace photo' : 'Upload photo'}
        </label>
        {value ? (
          <button
            type="button"
            onClick={() => onChange(null)}
            className="inline-flex min-h-11 items-center gap-1 rounded-control px-2 text-xs font-semibold text-neutral-text transition-colors hover:bg-paper"
          >
            <X className="h-4 w-4" aria-hidden="true" />
            Remove
          </button>
        ) : null}
      </div>
      {value ? (
        <span className="break-all text-xs text-muted">{value.name}</span>
      ) : null}
      {rejected ?? error ? (
        <span role="alert" className="text-xs font-medium text-danger">
          {rejected ?? error}
        </span>
      ) : null}
    </div>
  )
}
