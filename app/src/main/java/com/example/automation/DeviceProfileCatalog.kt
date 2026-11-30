package com.example.automation

import android.content.Context
import android.os.Build
import android.webkit.WebSettings

data class SimulatedDeviceProfile(
    val id: String,
    val model: String,
    val androidVersion: String,
    val hardwareConcurrency: Int,
    val deviceMemoryGb: Int,
    val screenWidth: Int,
    val screenHeight: Int,
    val dpr: Float,
    val glVendor: String,
    val glRenderer: String,
    val locale: String = "en-US"
) {
    private fun jsQuote(value: String): String {
        val sb = StringBuilder(value.length + 4)
        sb.append('\'')
        for (ch in value) {
            when (ch) {
                '\\' -> sb.append("\\\\")
                '\'' -> sb.append("\\'")
                '"' -> sb.append("\\\"")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> sb.append(ch)
            }
        }
        sb.append('\'')
        return sb.toString()
    }

    fun buildUserAgent(chromeVersion: String): String {
        val cleanChrome = chromeVersion.ifBlank { "131.0.0.0" }
        return "Mozilla/5.0 (Linux; Android $androidVersion; $model) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$cleanChrome Mobile Safari/537.36"
    }

    fun buildDocumentStartStealthJs(
        chromeFullVersion: String,
        chromeMajorVersion: String,
        sessionSeed: Int
    ): String {
        val modelJson = jsQuote(model)
        val androidVerJson = jsQuote("$androidVersion.0.0")
        val fullVerJson = jsQuote(chromeFullVersion)
        val majorVerJson = jsQuote(chromeMajorVersion)
        val glVendorJson = jsQuote(glVendor)
        val glRendererJson = jsQuote(glRenderer)
        val localeJson = jsQuote(locale)
        val seed = (sessionSeed and 0x7FFF).coerceAtLeast(1)

        return """
            (function() {
              if (window.__atStealthApplied) return;
              window.__atStealthApplied = true;
              try {
                Object.defineProperty(navigator, 'webdriver', { get: function() { return undefined; }, configurable: true });
              } catch(e) {}
              try {
                if (!window.chrome) {
                  Object.defineProperty(window, 'chrome', {
                    value: { runtime: {} },
                    configurable: true
                  });
                }
              } catch(e) {}
              try {
                Object.defineProperty(navigator, 'platform', { get: function() { return 'Linux armv8l'; }, configurable: true });
                Object.defineProperty(navigator, 'vendor', { get: function() { return 'Google Inc.'; }, configurable: true });
                Object.defineProperty(navigator, 'pdfViewerEnabled', { get: function() { return false; }, configurable: true });
              } catch(e) {}
              try {
                Object.defineProperty(navigator, 'hardwareConcurrency', { get: function() { return $hardwareConcurrency; }, configurable: true });
              } catch(e) {}
              try {
                Object.defineProperty(navigator, 'deviceMemory', { get: function() { return $deviceMemoryGb; }, configurable: true });
              } catch(e) {}
              try {
                Object.defineProperty(navigator, 'maxTouchPoints', { get: function() { return 5; }, configurable: true });
              } catch(e) {}
              try {
                Object.defineProperty(navigator, 'languages', { get: function() { return [$localeJson, 'en']; }, configurable: true });
              } catch(e) {}
              try {
                if (!navigator.connection) {
                  Object.defineProperty(navigator, 'connection', {
                    get: function() { return { effectiveType: '4g', rtt: 50, downlink: 10, saveData: false }; },
                    configurable: true
                  });
                }
              } catch(e) {}
              try {
                var brands = [
                  { brand: 'Not A(Brand', version: '99' },
                  { brand: 'Chromium', version: $majorVerJson },
                  { brand: 'Google Chrome', version: $majorVerJson }
                ];
                var fullBrands = [
                  { brand: 'Not A(Brand', version: '99.0.0.0' },
                  { brand: 'Chromium', version: $fullVerJson },
                  { brand: 'Google Chrome', version: $fullVerJson }
                ];
                var uaDataObj = {
                  brands: brands,
                  mobile: true,
                  platform: 'Android',
                  getHighEntropyValues: function(hints) {
                    return Promise.resolve({
                      architecture: '',
                      bitness: '',
                      brands: brands,
                      fullVersionList: fullBrands,
                      mobile: true,
                      model: $modelJson,
                      platform: 'Android',
                      platformVersion: $androidVerJson,
                      uaFullVersion: $fullVerJson,
                      wow64: false
                    });
                  },
                  toJSON: function() {
                    return { brands: brands, mobile: true, platform: 'Android' };
                  }
                };
                Object.defineProperty(navigator, 'userAgentData', { get: function() { return uaDataObj; }, configurable: true });
              } catch(e) {}
              try {
                var sw = $screenWidth;
                var sh = $screenHeight;
                if (window.screen) {
                  Object.defineProperty(window.screen, 'width', { get: function() { return sw; }, configurable: true });
                  Object.defineProperty(window.screen, 'height', { get: function() { return sh; }, configurable: true });
                  Object.defineProperty(window.screen, 'availWidth', { get: function() { return sw; }, configurable: true });
                  Object.defineProperty(window.screen, 'availHeight', { get: function() { return sh; }, configurable: true });
                  Object.defineProperty(window.screen, 'colorDepth', { get: function() { return 24; }, configurable: true });
                  Object.defineProperty(window.screen, 'pixelDepth', { get: function() { return 24; }, configurable: true });
                }
                Object.defineProperty(window, 'devicePixelRatio', { get: function() { return $dpr; }, configurable: true });
                if (window.outerWidth < 300) {
                  Object.defineProperty(window, 'outerWidth', { get: function() { return sw; }, configurable: true });
                  Object.defineProperty(window, 'outerHeight', { get: function() { return sh; }, configurable: true });
                }
              } catch(e) {}
              try {
                var patchGl = function(proto) {
                  if (!proto || !proto.getParameter || proto.__atGlPatched) return;
                  var orig = proto.getParameter;
                  proto.getParameter = function(p) {
                    if (p === 37445) return $glVendorJson;
                    if (p === 37446) return $glRendererJson;
                    return orig.apply(this, arguments);
                  };
                  proto.__atGlPatched = true;
                };
                if (typeof WebGLRenderingContext !== 'undefined') patchGl(WebGLRenderingContext.prototype);
                if (typeof WebGL2RenderingContext !== 'undefined') patchGl(WebGL2RenderingContext.prototype);
              } catch(e) {}
              try {
                var seedVal = $seed;
                var origGetImageData = CanvasRenderingContext2D.prototype.getImageData;
                if (origGetImageData && !CanvasRenderingContext2D.prototype.__atImgPatched) {
                  CanvasRenderingContext2D.prototype.getImageData = function() {
                    var imgData = origGetImageData.apply(this, arguments);
                    try {
                      if (imgData && imgData.data && imgData.data.length >= 16) {
                        imgData.data[0] = imgData.data[0] ^ (seedVal & 1);
                        imgData.data[4] = imgData.data[4] ^ ((seedVal >> 1) & 1);
                      }
                    } catch(e) {}
                    return imgData;
                  };
                  CanvasRenderingContext2D.prototype.__atImgPatched = true;
                }
              } catch(e) {}
              try {
                var seedA = (($seed % 9) + 1) * 1e-7;
                if (typeof AudioBuffer !== 'undefined' && AudioBuffer.prototype.getChannelData && !AudioBuffer.prototype.__atAudioPatched) {
                  var origChannelData = AudioBuffer.prototype.getChannelData;
                  AudioBuffer.prototype.getChannelData = function() {
                    var arr = origChannelData.apply(this, arguments);
                    try {
                      if (arr && arr.length > 0 && !arr.__atNoised) {
                        arr[0] = arr[0] + seedA;
                        arr.__atNoised = true;
                      }
                    } catch(e) {}
                    return arr;
                  };
                  AudioBuffer.prototype.__atAudioPatched = true;
                }
              } catch(e) {}
            })();
        """.trimIndent()
    }
}

object DeviceProfileCatalog {
    val PROFILES: List<SimulatedDeviceProfile> = listOf(
        SimulatedDeviceProfile("Samsung S24", "SM-S921B", "14", 8, 8, 360, 780, 3.0f, "Qualcomm", "Adreno (TM) 750"),
        SimulatedDeviceProfile("Pixel 8", "Pixel 8", "14", 8, 8, 412, 915, 2.625f, "ARM", "Mali-G715-Immortalis MC7"),
        SimulatedDeviceProfile("OnePlus 12", "CPH2581", "14", 8, 12, 412, 919, 3.0f, "Qualcomm", "Adreno (TM) 750"),
        SimulatedDeviceProfile("Xiaomi 14", "23127PN0CG", "14", 8, 12, 393, 873, 3.0f, "Qualcomm", "Adreno (TM) 750"),
        SimulatedDeviceProfile("Samsung A54", "SM-A546B", "13", 8, 8, 360, 800, 3.0f, "ARM", "Mali-G68 MP5"),
        SimulatedDeviceProfile("Redmi Note 13", "23129RA5FL", "13", 8, 6, 393, 873, 2.75f, "Qualcomm", "Adreno (TM) 610"),
        SimulatedDeviceProfile("Pixel 7", "Pixel 7", "13", 8, 8, 412, 915, 2.625f, "ARM", "Mali-G710 MP7"),
        SimulatedDeviceProfile("Realme 12 Pro", "RMX3842", "14", 8, 8, 360, 800, 3.0f, "Qualcomm", "Adreno (TM) 710"),
        SimulatedDeviceProfile("Samsung S23", "SM-S911B", "14", 8, 8, 360, 780, 3.0f, "Qualcomm", "Adreno (TM) 740"),
        SimulatedDeviceProfile("OnePlus 11", "CPH2449", "13", 8, 8, 412, 919, 3.5f, "Qualcomm", "Adreno (TM) 740"),
        SimulatedDeviceProfile("POCO X6", "23122PCD1G", "14", 8, 8, 393, 873, 3.0f, "Qualcomm", "Adreno (TM) 710"),
        SimulatedDeviceProfile("Vivo V30", "V2318", "14", 8, 8, 384, 854, 2.8125f, "Qualcomm", "Adreno (TM) 720"),
        SimulatedDeviceProfile("Pixel 9", "Pixel 9", "15", 8, 12, 412, 924, 2.625f, "ARM", "Mali-G715-Immortalis MC7"),
        SimulatedDeviceProfile("Samsung S25", "SM-S931B", "15", 8, 12, 360, 780, 3.0f, "Qualcomm", "Adreno (TM) 830"),
        SimulatedDeviceProfile("Oppo Reno 11", "CPH2599", "14", 8, 8, 360, 800, 3.0f, "ARM", "Mali-G610 MC6"),
        SimulatedDeviceProfile("Pixel 9 Pro", "Pixel 9 Pro", "16", 8, 16, 412, 915, 2.625f, "ARM", "Mali-G715-Immortalis MC7"),
        SimulatedDeviceProfile("Samsung A34", "SM-A346B", "13", 8, 6, 360, 800, 3.0f, "ARM", "Mali-G68 MC4"),
        SimulatedDeviceProfile("Pixel 8a", "Pixel 8a", "14", 8, 8, 412, 915, 2.625f, "ARM", "Mali-G715-Immortalis MC7"),
        SimulatedDeviceProfile("OnePlus 13", "CPH2653", "15", 8, 12, 412, 919, 3.0f, "Qualcomm", "Adreno (TM) 830"),
        SimulatedDeviceProfile("Xiaomi 15", "24129PN74G", "15", 8, 12, 393, 873, 3.0f, "Qualcomm", "Adreno (TM) 830"),
        SimulatedDeviceProfile("Samsung S22", "SM-S901E", "12", 8, 8, 360, 780, 3.0f, "Qualcomm", "Adreno (TM) 730"),
        SimulatedDeviceProfile("Redmi Note 12", "23021RAA2Y", "12", 8, 6, 393, 873, 2.75f, "Qualcomm", "Adreno (TM) 610"),
        SimulatedDeviceProfile("Pixel 6a", "Pixel 6a", "12", 8, 6, 412, 915, 2.625f, "ARM", "Mali-G78 MP20"),
        SimulatedDeviceProfile("Samsung M34", "SM-M346B", "14", 8, 6, 360, 800, 3.0f, "ARM", "Mali-G68 MP4")
    )

    fun profileFor(tabIndex: Int, rotation: Int): SimulatedDeviceProfile {
        val safeTab = tabIndex.coerceAtLeast(0) % 4
        val safeRot = rotation.coerceAtLeast(0)
        // Each of the 4 tabs owns a disjoint 6-device pool so no two tabs ever share a device profile
        val idx = (safeTab + (safeRot * 4)) % PROFILES.size
        return PROFILES[idx]
    }

    fun extractChromeVersion(context: Context): Pair<String, String> {
        val rawUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull().orEmpty()
        return parseChromeVersionFromUa(rawUa)
    }

    fun parseChromeVersionFromUa(rawUa: String): Pair<String, String> {
        val match = Regex("Chrome/(\\d+)(?:\\.(\\d+\\.\\d+\\.\\d+))?").find(rawUa)
        if (match != null) {
            val major = match.groupValues[1].ifBlank { "131" }
            val tail = match.groupValues[2].ifBlank { "0.0.0" }
            return "$major.$tail" to major
        }
        val fallbackMajor = if (Build.VERSION.SDK_INT >= 34) "131" else "124"
        return "$fallbackMajor.0.0.0" to fallbackMajor
    }
}
