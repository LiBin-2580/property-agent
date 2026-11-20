// Only an opaque operation number and its purpose survive a reload. Neither the session guard,
// the submitted body nor the business result is browser storage.
type ReceiptKind = 'current' | 'candidate' | 'advice'
type Receipt = { key: string, kind: ReceiptKind }
export type ReceiptLookup = 'idle' | 'unavailable' | 'not-found'
const uuid = /^[a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12}$/i
const storageKey = (scope: string, advice: boolean) =>
  'assistant-receipt:' + scope.split('/').slice(0,3).join('/') + (advice ? ':advice' : ':model')

function store(name: string, text: string) {
  try { window.sessionStorage.setItem(name,text) }
  catch { window.history.replaceState({...window.history.state,[name]:text},'') }
}
function read(name: string): unknown {
  let text: unknown
  try { text=window.sessionStorage.getItem(name) } catch { /* browser may disallow storage */ }
  return text ?? window.history.state?.[name]
}
export function rememberReceipt(scope: string, receipt: Receipt) {
  store(storageKey(scope,receipt.kind==='advice'),JSON.stringify(receipt))
}
export function savedReceipt(scope: string, advice: boolean): Receipt | undefined {
  const text = read(storageKey(scope,advice))
  if (typeof text!=='string') return
  try {
    const data=JSON.parse(text)
    if (typeof data.key==='string' && uuid.test(data.key) &&
        (advice ? data.kind==='advice' : ['current','candidate'].includes(data.kind))) {
      return {key:data.key,kind:data.kind}
    }
  } catch { /* A corrupt locator never authorizes a write. */ }
}
function remove(name: string) {
  try { window.sessionStorage.removeItem(name) } catch { /* history fallback */ }
  if (window.history.state?.[name]) {
    const updated={...window.history.state}
    delete updated[name]
    window.history.replaceState(updated,'')
  }
}
export function forgetReceipt(scope: string, advice: boolean) {
  remove(storageKey(scope,advice))
}

// A finished candidate can still be promoted while a separate diagnostic is pending.
export function rememberCandidateProof(scope: string, turnId: string) {
  store(storageKey(scope,false)+':proof',turnId)
}
export function candidateProofLocator(scope: string): string | undefined {
  const value=read(storageKey(scope,false)+':proof')
  return typeof value==='string' && uuid.test(value) ? value : undefined
}
export function forgetCandidateProof(scope: string) {
  remove(storageKey(scope,false)+':proof')
}
