import rawBundle from "./default_bundle.json";
import { SduiBundleSchema, type SduiBundle } from "./schema";

export const DEFAULT_BUNDLE: SduiBundle = SduiBundleSchema.parse(rawBundle);

export function cloneBundle(bundle: SduiBundle): SduiBundle {
  return JSON.parse(JSON.stringify(bundle)) as SduiBundle;
}
