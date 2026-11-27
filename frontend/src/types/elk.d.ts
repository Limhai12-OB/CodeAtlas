// Vite `?url` import of the ELK worker script (classic worker, loaded by elk-api).
declare module 'elkjs/lib/elk-worker.min.js?url' {
  const url: string
  export default url
}
