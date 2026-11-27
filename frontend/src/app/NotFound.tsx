import { Link } from 'react-router'

export function NotFound() {
  return (
    <div className="grid h-dvh place-items-center text-center">
      <div>
        <p className="font-mono text-xs text-muted-foreground">404</p>
        <h1 className="mt-1 text-lg font-semibold">Page not found</h1>
        <Link to="/" className="mt-3 inline-block text-primary underline-offset-4 hover:underline">
          Back to projects
        </Link>
      </div>
    </div>
  )
}
