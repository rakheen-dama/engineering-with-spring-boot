import type { HlsConfig, LoaderResponse, LoadPolicy, RetryConfig } from "hls.js";
import type { WatchAddress } from "../logic/address";

/** A file is tried three times, which takes about 15 s at most before the page says that the clip can't be loaded. */
const MORE_TRIES = 2;

/** docs-media.md, "Risk 4", and what contracts/README.md says about an edge that doesn't answer. */
/** `address` is asked for at each request: the player is there before it is. */
export function hlsConfig(address: () => WatchAddress | null): Partial<HlsConfig> {
  const shouldRetry: RetryConfig["shouldRetry"] = (_config, tries, _timeout, response?: LoaderResponse) => {
    if (tries >= MORE_TRIES) return false;
    if (response && (response.code === 403 || response.code === 410)) address()?.refused(response.url);
    return response?.code !== 404;
  };
  const retry: RetryConfig = { maxNumRetry: MORE_TRIES, retryDelayMs: 1000, maxRetryDelayMs: 2000, shouldRetry };
  const policy = (maxLoadTimeMs: number): LoadPolicy => ({ default: { maxTimeToFirstByteMs: 4000, maxLoadTimeMs, timeoutRetry: retry, errorRetry: retry } });
  return {
    maxBufferLength: 20,
    maxMaxBufferLength: 20,
    backBufferLength: 30,
    startLevel: -1,
    abrEwmaFastVoD: 2,
    autoStartLoad: false,
    enableWorker: false, // the page's content policy allows none, and this build has none to start
    manifestLoadPolicy: policy(10_000),
    playlistLoadPolicy: policy(10_000),
    fragLoadPolicy: policy(120_000),
    xhrSetup: async (xhr, url) => xhr.open("GET", (await address()?.current(url)) ?? url, true),
  };
}
