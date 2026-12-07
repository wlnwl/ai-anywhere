import { existsSync } from 'node:fs';
import { join } from 'node:path';
import { DEVICE_ID_PATTERN } from '../shared/device-auth.js';

export type OperatorFeature = 'terminal' | 'android';
export function hasOperatorGrant(stateDir: string, feature: OperatorFeature, deviceId: string) {
  return DEVICE_ID_PATTERN.test(deviceId) && existsSync(join(stateDir, 'operator-grants', feature, deviceId));
}
