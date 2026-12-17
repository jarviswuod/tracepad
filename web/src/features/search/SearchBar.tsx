import { useRef, type KeyboardEvent } from 'react'
import { Icon, IconButton } from '../../ui/icons'
import './search.css'

type SearchBarProps = {
  query: string
  includeArchived: boolean
  onQuery: (query: string) => void
  onIncludeArchived: (include: boolean) => void
  /**
   * "box" is the wider screens' filled box with the switch beside it. "row" is the narrow
   * screen's search row (task 37.11): a back arrow, the input and Clear, with the switch in a
   * row of its own under the bar.
   */
  variant?: 'box' | 'row'
  /** The back arrow and Esc in the row. */
  onClose?: () => void
}

/** Keep's filled search box, with a clear button once there's text, and the switch that brings archived notes into the results. */
export function SearchBar({
  query,
  includeArchived,
  onQuery,
  onIncludeArchived,
  variant = 'box',
  onClose,
}: SearchBarProps) {
  const inputRef = useRef<HTMLInputElement>(null)
  const input = (
    <input
      ref={inputRef}
      type="search"
      aria-label="Search"
      placeholder="Search"
      autoFocus={variant === 'row'}
      value={query}
      onChange={(event) => onQuery(event.target.value)}
    />
  )
  const clear =
    query !== '' ? (
      <IconButton
        className="search-clear"
        label="Clear search"
        icon="close"
        onClick={() => {
          onQuery('')
          inputRef.current?.focus()
        }}
      />
    ) : null
  const archivedSwitch = (
    <label>
      <input
        type="checkbox"
        role="switch"
        checked={includeArchived}
        onChange={(event) => onIncludeArchived(event.target.checked)}
      />
      Include archived
    </label>
  )
  if (variant === 'row') {
    const onKeyDown = (event: KeyboardEvent<HTMLDivElement>) => {
      if (event.key !== 'Escape') return
      event.preventDefault()
      onClose?.()
    }
    return (
      <>
        <div className="search-row is-open" onKeyDown={onKeyDown}>
          <IconButton className="search-back" label="Close search" icon="arrowBack" onClick={() => onClose?.()} />
          {input}
          {clear}
        </div>
        <div className="search-archived-row" onKeyDown={onKeyDown}>
          {archivedSwitch}
        </div>
      </>
    )
  }
  return (
    <div className="search-row">
      <div className="search-box">
        <button
          type="button"
          className="icon-button search-icon"
          aria-label="Search"
          title="Search"
          onClick={() => inputRef.current?.focus()}
        >
          <Icon name="search" />
        </button>
        {input}
        {clear}
      </div>
      {archivedSwitch}
    </div>
  )
}
