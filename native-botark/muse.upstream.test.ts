import { EventEmitter } from 'node:events'
import { afterEach, expect, it, vi } from 'vitest'
import { MuseNativeGateway } from '../muse-native/gateway'

// Runs in the pinned upstream checkout after prepare-botark-native.mjs.
const response = vi.hoisted(() => ({ status: 400, drain: vi.fn() }))
vi.mock('ws', () => ({
  default: class extends EventEmitter {
    constructor() {
      super()
      queueMicrotask(() => this.emit('unexpected-response', {}, { statusCode: response.status, resume: response.drain }))
    }
    terminate() {}
  }
}))

afterEach(() => vi.clearAllMocks())

it.each([400, 401, 403, 429, 503])('rechecks the lease on a rejected %i upgrade without an extra request', async status => {
  response.status = status
  const gateway = new MuseNativeGateway({ fetch: async () => { throw new Error('unexpected external call') } })
  const credentials = vi.fn(async (_opts: { forceRefresh?: boolean }) => ({ vmId: 'unit', authToken: 'unit' }))
  Object.assign(gateway, { cp: { credentials } })
  try {
    const code = status === 401 || status === 403 ? 'signed_out' : 'handshake_failed'
    for (let i = 0; i < 3; ++i) await expect(gateway.connect()).rejects.toMatchObject({ status, code })
    const login = code === 'signed_out'
    expect(credentials.mock.calls.map(([arg]) => arg.forceRefresh)).toEqual([false, login || status === 400, login])
    expect(response.drain).toHaveBeenCalledTimes(3)
  } finally {
    gateway.close()
  }
})
