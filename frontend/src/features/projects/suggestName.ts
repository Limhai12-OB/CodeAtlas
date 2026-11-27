const GITHUB_URL = /^https:\/\/(?:www\.)?github\.com\/([A-Za-z0-9-]+)\/([A-Za-z0-9._-]+?)(?:\.git)?\/?$/i

/** Suggests a project name from a GitHub URL ("spring-petclinic") or file name ("shop.zip" → "shop"). */
export function suggestName(source: string): string {
  const gh = GITHUB_URL.exec(source.trim())
  if (gh) return gh[2]!
  return source.replace(/\.zip$/i, '').trim()
}
