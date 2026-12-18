// Embedded browsers can allow cookies while blocking local storage.
export type Preference = 'icp.locale' | 'icp.sidebar'

export function getPreference(key: Preference) {
  try {
    return localStorage.getItem(key)
  } catch {
    return null
  }
}

export function savePreference(key: Preference, value: string) {
  try {
    localStorage.setItem(key, value)
  } catch {
    // The current page keeps its in-memory selection.
  }
}
