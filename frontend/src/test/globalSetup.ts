// Runs once before the UI tests: they need the real backend, so stop early with a clear message
// instead of letting every test time out.

const API_BASE = ((import.meta.env.VITE_API_URL as string | undefined) ?? 'http://localhost:8080/api').replace(/\/$/, '')
const EMAIL = 'custodian@cit.edu'
const PASSWORD: string = import.meta.env.E2E_PASSWORD ?? 'DevPassword1!'

export default async function checkBackend() {
  let response: Response
  try {
    response = await fetch(`${API_BASE}/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email: EMAIL, password: PASSWORD, portal: 'CENTRAL' }),
      signal: AbortSignal.timeout(30_000),
    })
  } catch {
    throw new Error(
      `The UI tests use the real backend, but nothing answered at ${API_BASE}. ` +
        'Start it first (backend: ./mvnw spring-boot:run), or set VITE_API_URL.',
    )
  }
  if (!response.ok) {
    throw new Error(
      `The backend at ${API_BASE} refused the test sign-in for ${EMAIL} (HTTP ${response.status}). ` +
        'The tests use the seed accounts; set E2E_PASSWORD if their password is not DevPassword1!.',
    )
  }
}
