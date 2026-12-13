import { useRef } from 'react'
import { Icon, IconButton } from '../../ui/icons'
import './search.css'

type SearchBarProps = {
  query: string
  includeArchived: boolean
  onQuery: (query: string) => void
  onIncludeArchived: (include: boolean) => void
}

/** Keep's filled search box, with a clear button once there's text, and the switch that brings archived notes into the results. */
export function SearchBar({ query, includeArchived, onQuery, onIncludeArchived }: SearchBarProps) {
  const inputRef = useRef<HTMLInputElement>(null)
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
        <input
          ref={inputRef}
          type="search"
          aria-label="Search"
          placeholder="Search"
          value={query}
          onChange={(event) => onQuery(event.target.value)}
        />
        {query !== '' ? (
          <IconButton
            className="search-clear"
            label="Clear search"
            icon="close"
            onClick={() => {
              onQuery('')
              inputRef.current?.focus()
            }}
          />
        ) : null}
      </div>
      <label>
        <input
          type="checkbox"
          role="switch"
          checked={includeArchived}
          onChange={(event) => onIncludeArchived(event.target.checked)}
        />
        Include archived
      </label>
    </div>
  )
}
