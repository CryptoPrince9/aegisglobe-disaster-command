/**
 * AegisGlobe Interactive 3D WebGL Earth Engine + Automatic 2D Canvas Fallback.
 * Supports Natural Earth TopoJSON coastlines, solar day/night terminator,
 * atmospheric halo, zoom-reactive spatial clustering, GPS danger dome,
 * antimeridian-safe projection, and deterministic click hit-testing.
 */
(function (global) {
  "use strict";

  var GLOBE_RADIUS = 100;
  var EARTH_RADIUS_KM = 6371.0;
  var DEG2RAD = Math.PI / 180;
  var RAD2DEG = 180 / Math.PI;

  var SEVERITY_RANK = { red: 0, orange: 1, yellow: 2, green: 3 };
  var SEVERITY_COLORS = {
    red: "#EF4444",
    orange: "#F97316",
    yellow: "#EAB308",
    green: "#22C55E"
  };
  var DOMAIN_COLORS = {
    natural: "#22D3EE",
    non_natural: "#E879F9"
  };

  function clamp(val, min, max) {
    return Math.max(min, Math.min(max, val));
  }

  function wrapLon(lon) {
    var n = Number(lon);
    if (!Number.isFinite(n)) return 0;
    if (n > 180 || n < -180) {
      n = ((((n + 180) % 360) + 360) % 360) - 180;
    }
    return n;
  }

  function clampLat(lat) {
    var n = Number(lat);
    if (!Number.isFinite(n)) return 0;
    return clamp(n, -90, 90);
  }

  function shortestLonDelta(fromLon, toLon) {
    var diff = wrapLon(toLon - fromLon);
    if (diff > 180) diff -= 360;
    if (diff < -180) diff += 360;
    return diff;
  }

  function getSunDirectionLatLon(dateObj) {
    var now = dateObj || new Date();
    var start = new Date(Date.UTC(now.getUTCFullYear(), 0, 0));
    var dayOfYear = Math.floor((now - start) / 86400000);
    var decl = -23.44 * Math.cos((2 * Math.PI / 365) * (dayOfYear + 10));
    var utcHours = now.getUTCHours() + now.getUTCMinutes() / 60 + now.getUTCSeconds() / 3600;
    var subsolarLon = wrapLon((12 - utcHours) * 15);
    return { lat: decl, lon: subsolarLon };
  }

  function latLonToVec3Array(lat, lon, radius) {
    var r = Number.isFinite(radius) ? radius : GLOBE_RADIUS;
    var cLat = clampLat(lat);
    var wLon = wrapLon(lon);
    var phi = (90 - cLat) * DEG2RAD;
    var theta = (wLon + 180) * DEG2RAD;
    return [
      -r * Math.sin(phi) * Math.cos(theta),
      r * Math.cos(phi),
      r * Math.sin(phi) * Math.sin(theta)
    ];
  }

  function fetchAtlasJson(url) {
    if (typeof global.fetch === "function") {
      return global.fetch(url, { cache: "force-cache" }).then(function (resp) {
        if (!resp.ok) throw new Error("Atlas HTTP " + resp.status);
        return resp.json();
      }).catch(function (err) {
        if (global.location && global.location.protocol === "file:") {
          return xhrAtlas(url);
        }
        throw err;
      });
    }
    return xhrAtlas(url);
  }

  function xhrAtlas(url) {
    return new Promise(function (resolve, reject) {
      try {
        var xhr = new XMLHttpRequest();
        xhr.open("GET", url, true);
        xhr.onload = function () {
          if (xhr.status === 200 || xhr.status === 0) {
            resolve(JSON.parse(xhr.responseText));
          } else {
            reject(new Error("Atlas XHR " + xhr.status));
          }
        };
        xhr.onerror = function () { reject(new Error("Atlas XHR error")); };
        xhr.send();
      } catch (e) {
        reject(e);
      }
    });
  }

  function AegisGlobeCanvas(container, options) {
    if (!container) {
      throw new Error("AegisGlobeCanvas requires a valid container element");
    }
    this.container = container;
    this.options = options || {};
    this.hazards = [];
    this.renderItems = [];
    this.projectedMarkers = [];
    this.selectedHazardId = null;
    this.hoveredItem = null;
    this.userLocation = null; // { lat, lon, radiusKm, status }
    this.watchlistPins = [];
    this.atlasData = null;
    this.landPolygons = [];
    this.countryFeatures = [];
    this.countrySegments = [];
    this.coastSegments = [];
    this.informOverlay = {
      layer: "off",
      data: null,
      byNum: {},
      shadedCountries: 0
    };

    this.width = Math.max(280, container.clientWidth || 800);
    this.height = Math.max(240, container.clientHeight || 600);
    this.dpr = Math.min(2, global.devicePixelRatio || 1);

    // Camera view state
    this.curLat = 20;
    this.curLon = 25;
    this.curZoom = 1.25;
    this.targetLat = 20;
    this.targetLon = 25;
    this.targetZoom = 1.25;

    this.reducedMotion = Boolean(
      global.matchMedia && global.matchMedia("(prefers-reduced-motion: reduce)").matches
    );

    this.mode = (this.options.forceFallback || this.options.prefer2D || !global.THREE) ? "2d" : "pending";
    this.destroyed = false;
    this.rafId = null;
    this.pulsePhase = 0;

    // Drag / pinch state
    this.pointers = new Map();
    this.isDragging = false;
    this.dragMoved = false;
    this.lastPointer = { x: 0, y: 0 };
    this.downPointer = { x: 0, y: 0 };
    this.lastPinchDist = null;

    this._initCanvases();
    this._initRenderer();
    this._bindEvents();
    this._loadWorldAtlas();
    this._startLoop();
  }

  AegisGlobeCanvas.prototype._initCanvases = function () {
    this.container.innerHTML = "";
    if (global.getComputedStyle && global.getComputedStyle(this.container).position === "static") {
      this.container.style.position = "relative";
    }
    this.container.style.overflow = "hidden";
    this.container.style.touchAction = "none";

    this.bgCanvas = document.createElement("canvas");
    this.bgCanvas.className = "aegis-globe-webgl-canvas";
    this.bgCanvas.setAttribute("data-testid", "globe-render-canvas");
    this.bgCanvas.style.cssText = "position:absolute;inset:0;width:100%;height:100%;display:block;";

    this.overlayCanvas = document.createElement("canvas");
    this.overlayCanvas.className = "aegis-globe-overlay-canvas";
    this.overlayCanvas.setAttribute("data-testid", "globe-overlay-canvas");
    this.overlayCanvas.style.cssText = "position:absolute;inset:0;width:100%;height:100%;display:block;pointer-events:none;";

    this.container.appendChild(this.bgCanvas);
    this.container.appendChild(this.overlayCanvas);
    this.overlayCtx = this.overlayCanvas.getContext("2d");
    this._resizeCanvases();
  };

  AegisGlobeCanvas.prototype._resizeCanvases = function () {
    this.width = Math.max(240, this.container.clientWidth || 800);
    this.height = Math.max(200, this.container.clientHeight || 600);
    this.dpr = Math.min(2, global.devicePixelRatio || 1);

    this.overlayCanvas.width = Math.round(this.width * this.dpr);
    this.overlayCanvas.height = Math.round(this.height * this.dpr);

    if (this.mode === "webgl" && this.renderer && this.camera) {
      this.renderer.setPixelRatio(this.dpr);
      this.renderer.setSize(this.width, this.height, false);
      this.camera.aspect = this.width / this.height;
      this.camera.updateProjectionMatrix();
    } else if (this.mode === "2d") {
      this.bgCanvas.width = Math.round(this.width * this.dpr);
      this.bgCanvas.height = Math.round(this.height * this.dpr);
      if (!this.bg2dCtx) {
        this.bg2dCtx = this.bgCanvas.getContext("2d");
      }
    }
  };

  AegisGlobeCanvas.prototype._initRenderer = function () {
    if (this.options.forceFallback || this.options.prefer2D || !global.THREE) {
      this._activate2DFallback();
      return;
    }

    try {
      this._bordersAdded = false;
      var THREE = global.THREE;
      var renderer = new THREE.WebGLRenderer({
        canvas: this.bgCanvas,
        antialias: true,
        alpha: false,
        powerPreference: "high-performance"
      });
      renderer.setPixelRatio(this.dpr);
      renderer.setSize(this.width, this.height, false);
      renderer.setClearColor(0x070b12, 1);

      var scene = new THREE.Scene();
      var camera = new THREE.PerspectiveCamera(42, this.width / this.height, 1, 2000);

      // Build Earth Texture Canvas (updated once TopoJSON lands load)
      var texCanvas = document.createElement("canvas");
      texCanvas.width = 2048;
      texCanvas.height = 1024;
      var texCtx = texCanvas.getContext("2d");
      texCtx.fillStyle = "#081220";
      texCtx.fillRect(0, 0, texCanvas.width, texCanvas.height);

      var earthTexture = new THREE.CanvasTexture(texCanvas);
      earthTexture.wrapS = THREE.RepeatWrapping;
      earthTexture.wrapT = THREE.ClampToEdgeWrapping;
      if (THREE.SRGBColorSpace !== undefined) {
        earthTexture.colorSpace = THREE.SRGBColorSpace;
      }
      earthTexture.anisotropy = 4;

      var sun = getSunDirectionLatLon();
      var sunVec = latLonToVec3Array(sun.lat, sun.lon, 1);

      var earthMaterial = new THREE.ShaderMaterial({
        uniforms: {
          uMap: { value: earthTexture },
          uSunDir: { value: new THREE.Vector3(sunVec[0], sunVec[1], sunVec[2]).normalize() }
        },
        vertexShader: [
          "varying vec2 vUv;",
          "varying vec3 vWorldNormal;",
          "void main() {",
          "  vUv = uv;",
          "  vWorldNormal = normalize(mat3(modelMatrix) * normal);",
          "  gl_Position = projectionMatrix * modelViewMatrix * vec4(position, 1.0);",
          "}"
        ].join("\n"),
        fragmentShader: [
          "uniform sampler2D uMap;",
          "uniform vec3 uSunDir;",
          "varying vec2 vUv;",
          "varying vec3 vWorldNormal;",
          "void main() {",
          "  vec3 base = texture2D(uMap, vUv).rgb;",
          "  float ndotl = dot(normalize(vWorldNormal), normalize(uSunDir));",
          "  float dayFactor = smoothstep(-0.16, 0.22, ndotl);",
          "  float twilight = exp(-pow(ndotl * 6.5, 2.0)) * 0.14;",
          "  vec3 nightColor = base * 0.58 + vec3(0.01, 0.02, 0.04);",
          "  vec3 dayColor = base * 1.24 + vec3(0.02, 0.05, 0.08);",
          "  vec3 col = mix(nightColor, dayColor, dayFactor);",
          "  col += vec3(0.14, 0.45, 0.72) * twilight;",
          "  gl_FragColor = vec4(col, 1.0);",
          "}"
        ].join("\n")
      });

      var earthMesh = new THREE.Mesh(
        new THREE.SphereGeometry(GLOBE_RADIUS, 72, 48),
        earthMaterial
      );
      scene.add(earthMesh);

      // Atmospheric Fresnel rim glow
      var atmoMaterial = new THREE.ShaderMaterial({
        side: THREE.BackSide,
        transparent: true,
        blending: THREE.AdditiveBlending,
        depthWrite: false,
        vertexShader: [
          "varying vec3 vNormal;",
          "varying vec3 vViewPos;",
          "void main() {",
          "  vec4 mvPos = modelViewMatrix * vec4(position, 1.0);",
          "  vViewPos = -mvPos.xyz;",
          "  vNormal = normalize(normalMatrix * normal);",
          "  gl_Position = projectionMatrix * mvPos;",
          "}"
        ].join("\n"),
        fragmentShader: [
          "varying vec3 vNormal;",
          "varying vec3 vViewPos;",
          "void main() {",
          "  float viewDot = dot(normalize(vNormal), normalize(vViewPos));",
          "  float rim = pow(clamp(0.62 - viewDot, 0.0, 1.0), 3.0);",
          "  gl_FragColor = vec4(0.13, 0.83, 0.93, rim * 0.42);",
          "}"
        ].join("\n")
      });
      var atmoMesh = new THREE.Mesh(
        new THREE.SphereGeometry(GLOBE_RADIUS * 1.075, 64, 48),
        atmoMaterial
      );
      scene.add(atmoMesh);

      // Subtle latitude / longitude graticule lines
      var gratPositions = [];
      for (var lat = -60; lat <= 60; lat += 30) {
        for (var lon = -180; lon < 180; lon += 6) {
          var p0 = latLonToVec3Array(lat, lon, GLOBE_RADIUS * 1.001);
          var p1 = latLonToVec3Array(lat, lon + 6, GLOBE_RADIUS * 1.001);
          gratPositions.push(p0[0], p0[1], p0[2], p1[0], p1[1], p1[2]);
        }
      }
      for (var gLon = -180; gLon < 180; gLon += 30) {
        for (var gLat = -84; gLat < 84; gLat += 6) {
          var q0 = latLonToVec3Array(gLat, gLon, GLOBE_RADIUS * 1.001);
          var q1 = latLonToVec3Array(gLat + 6, gLon, GLOBE_RADIUS * 1.001);
          gratPositions.push(q0[0], q0[1], q0[2], q1[0], q1[1], q1[2]);
        }
      }
      var gratGeom = new THREE.BufferGeometry();
      gratGeom.setAttribute("position", new THREE.Float32BufferAttribute(gratPositions, 3));
      var gratLines = new THREE.LineSegments(
        gratGeom,
        new THREE.LineBasicMaterial({ color: 0x1b3352, transparent: true, opacity: 0.45 })
      );
      scene.add(gratLines);

      var overlayGroup = new THREE.Group();
      scene.add(overlayGroup);

      this.mode = "webgl";
      this.renderer = renderer;
      this.scene = scene;
      this.camera = camera;
      this.earthTexCanvas = texCanvas;
      this.earthTexCtx = texCtx;
      this.earthTexture = earthTexture;
      this.earthMaterial = earthMaterial;
      this.overlayGroup = overlayGroup;

      var self = this;
      this.bgCanvas.addEventListener("webglcontextlost", function (e) {
        e.preventDefault();
        self._activate2DFallback();
      }, false);
    } catch (_webglErr) {
      this._activate2DFallback();
    }
  };

  AegisGlobeCanvas.prototype._activate2DFallback = function () {
    if (this.renderer) {
      try {
        this.renderer.dispose();
      } catch (_e) {}
      this.renderer = null;
    }
    this.mode = "2d";
    this.bg2dCtx = null;
    // Always recreate a fresh canvas element so a prior WebGL context never blocks 2D getContext
    if (this.container && this.bgCanvas && this.bgCanvas.parentNode === this.container) {
      var freshBg = document.createElement("canvas");
      freshBg.className = "aegis-globe-webgl-canvas";
      freshBg.setAttribute("data-testid", "globe-render-canvas");
      freshBg.style.cssText = "position:absolute;inset:0;width:100%;height:100%;display:block;";
      this.container.replaceChild(freshBg, this.bgCanvas);
      this.bgCanvas = freshBg;
      this._bindEvents();
    }
    this._resizeCanvases();
  };

  AegisGlobeCanvas.prototype.setRendererMode = function (nextMode) {
    if (nextMode === "2d") {
      this._activate2DFallback();
      return "2d";
    }
    if (nextMode === "webgl" && this.mode !== "webgl") {
      this.options.forceFallback = false;
      this.options.prefer2D = false;
      this.mode = "pending";
      this.bg2dCtx = null;
      this._initCanvases();
      this._initRenderer();
      this._bindEvents();
      if (this.atlasData) {
        this._applyAtlasToScene();
      }
      this._rebuild3DGpsRing();
    }
    return this.mode;
  };

  AegisGlobeCanvas.prototype._loadWorldAtlas = function () {
    var self = this;
    var url = this.options.worldAtlasUrl || "./js/vendor/countries-110m.json";
    fetchAtlasJson(url).then(function (atlas) {
      if (self.destroyed) return;
      self.atlasData = atlas;
      self._parseAtlasGeometry(atlas);
      self._applyAtlasToScene();
    }).catch(function () {
      // Keep running with graticule even if atlas fails
    });
  };

  AegisGlobeCanvas.prototype._parseAtlasGeometry = function (atlas) {
    if (!atlas || !global.topojson) return;

    this.landPolygons = [];
    this.countryFeatures = [];
    this.coastSegments = [];
    this.countrySegments = [];

    if (atlas.objects && atlas.objects.land) {
      var landGeo = global.topojson.feature(atlas, atlas.objects.land);
      var collectPoly = function (rings) {
        for (var r = 0; r < rings.length; r++) {
          if (rings[r] && rings[r].length > 2) {
            this.landPolygons.push(rings[r]);
          }
        }
      }.bind(this);

      if (landGeo.type === "FeatureCollection") {
        for (var i = 0; i < landGeo.features.length; i++) {
          var g = landGeo.features[i].geometry;
          if (!g) continue;
          if (g.type === "Polygon") collectPoly(g.coordinates);
          else if (g.type === "MultiPolygon") {
            for (var m = 0; m < g.coordinates.length; m++) collectPoly(g.coordinates[m]);
          }
        }
      } else if (landGeo.type === "MultiPolygon") {
        for (var k = 0; k < landGeo.coordinates.length; k++) collectPoly(landGeo.coordinates[k]);
      } else if (landGeo.type === "Polygon") {
        collectPoly(landGeo.coordinates);
      }

      var landMesh = global.topojson.mesh(atlas, atlas.objects.land);
      if (landMesh && Array.isArray(landMesh.coordinates)) {
        this.coastSegments = landMesh.coordinates;
      }
    }

    if (atlas.objects && atlas.objects.countries) {
      var countriesGeo = global.topojson.feature(atlas, atlas.objects.countries);
      if (countriesGeo && countriesGeo.type === "FeatureCollection" && Array.isArray(countriesGeo.features)) {
        for (var ci = 0; ci < countriesGeo.features.length; ci++) {
          var cf = countriesGeo.features[ci];
          if (!cf || !cf.geometry) continue;
          var rings = [];
          if (cf.geometry.type === "Polygon") {
            for (var r1 = 0; r1 < cf.geometry.coordinates.length; r1++) {
              if (cf.geometry.coordinates[r1] && cf.geometry.coordinates[r1].length > 2) {
                rings.push(cf.geometry.coordinates[r1]);
              }
            }
          } else if (cf.geometry.type === "MultiPolygon") {
            for (var p1 = 0; p1 < cf.geometry.coordinates.length; p1++) {
              var poly = cf.geometry.coordinates[p1];
              for (var r2 = 0; r2 < poly.length; r2++) {
                if (poly[r2] && poly[r2].length > 2) {
                  rings.push(poly[r2]);
                }
              }
            }
          }
          if (rings.length > 0) {
            this.countryFeatures.push({
              num: cf.id !== undefined && cf.id !== null ? String(cf.id).padStart(3, "0") : "",
              name: cf.properties && cf.properties.name ? String(cf.properties.name) : "",
              rings: rings
            });
          }
        }
      }

      var countryMesh = global.topojson.mesh(atlas, atlas.objects.countries, function (a, b) {
        return a !== b;
      });
      if (countryMesh && Array.isArray(countryMesh.coordinates)) {
        this.countrySegments = countryMesh.coordinates;
      }
    }
  };

  function informScoreToColor(score, alpha) {
    var val = Number(score);
    var a = alpha !== undefined ? alpha : 1;
    if (!Number.isFinite(val)) return a < 1 ? "rgba(18, 35, 56, " + a + ")" : "#122338";
    if (val >= 6.5) return a < 1 ? "rgba(185, 28, 28, " + a + ")" : "#991B1B";     // Very High
    if (val >= 5.0) return a < 1 ? "rgba(234, 88, 12, " + a + ")" : "#C2410C";     // High
    if (val >= 3.5) return a < 1 ? "rgba(202, 138, 4, " + a + ")" : "#A16207";     // Medium
    if (val >= 2.0) return a < 1 ? "rgba(22, 163, 74, " + a + ")" : "#166534";     // Low
    return a < 1 ? "rgba(15, 118, 110, " + a + ")" : "#115E59";                     // Very Low
  }

  AegisGlobeCanvas.prototype._resolveInformCountryScore = function (feature) {
    if (!this.informOverlay || this.informOverlay.layer === "off" || !this.informOverlay.byNum) {
      return null;
    }
    var entry = feature.num ? this.informOverlay.byNum[feature.num] : null;
    if (!entry) return null;
    var key = this.informOverlay.layer;
    var val = entry[key];
    return Number.isFinite(Number(val)) ? Number(val) : null;
  };

  AegisGlobeCanvas.prototype._paintEarthTexture = function () {
    if (!this.earthTexCtx || !this.earthTexCanvas) return;
    var ctx = this.earthTexCtx;
    var w = this.earthTexCanvas.width;
    var h = this.earthTexCanvas.height;
    ctx.fillStyle = "#081220";
    ctx.fillRect(0, 0, w, h);

    var drawRing = function (ring) {
      if (!ring || ring.length < 3) return;
      ctx.beginPath();
      for (var j = 0; j < ring.length; j++) {
        var lon = ring[j][0];
        var lat = ring[j][1];
        var px = ((lon + 180) / 360) * w;
        var py = ((90 - lat) / 180) * h;
        if (j === 0 || Math.abs(lon - ring[j - 1][0]) > 180) {
          ctx.moveTo(px, py);
        } else {
          ctx.lineTo(px, py);
        }
      }
      ctx.closePath();
      ctx.fill();
    };

    ctx.fillStyle = "#122338";
    for (var i = 0; i < this.landPolygons.length; i++) {
      drawRing(this.landPolygons[i]);
    }

    var shaded = 0;
    if (this.informOverlay && this.informOverlay.layer !== "off" && this.countryFeatures.length > 0) {
      for (var ci = 0; ci < this.countryFeatures.length; ci++) {
        var cf = this.countryFeatures[ci];
        var score = this._resolveInformCountryScore(cf);
        if (score === null) continue;
        shaded++;
        ctx.fillStyle = informScoreToColor(score, 0.88);
        for (var r = 0; r < cf.rings.length; r++) {
          drawRing(cf.rings[r]);
        }
      }
    }
    this.informOverlay.shadedCountries = shaded;

    if (this.earthTexture) {
      this.earthTexture.needsUpdate = true;
    }
  };

  AegisGlobeCanvas.prototype.setInformOverlay = function (informData, layerKey) {
    var validLayers = { off: true, risk: true, hazard: true, vulnerability: true, coping: true };
    var nextLayer = validLayers[layerKey] ? layerKey : "off";
    var byNum = {};
    if (informData && informData.countries) {
      var codes = Object.keys(informData.countries);
      for (var i = 0; i < codes.length; i++) {
        var entry = informData.countries[codes[i]];
        if (entry && entry.num) {
          byNum[String(entry.num).padStart(3, "0")] = entry;
        }
      }
    }
    this.informOverlay = {
      layer: nextLayer,
      data: informData || null,
      byNum: byNum,
      shadedCountries: 0
    };
    if (this.mode === "webgl") {
      this._paintEarthTexture();
    } else {
      // Count matched countries for 2D mode telemetry immediately
      var cnt = 0;
      if (nextLayer !== "off") {
        for (var j = 0; j < this.countryFeatures.length; j++) {
          if (this._resolveInformCountryScore(this.countryFeatures[j]) !== null) cnt++;
        }
      }
      this.informOverlay.shadedCountries = cnt;
    }
  };

  AegisGlobeCanvas.prototype.getInformOverlayState = function () {
    return {
      layer: this.informOverlay ? this.informOverlay.layer : "off",
      shadedCountries: this.informOverlay ? this.informOverlay.shadedCountries : 0
    };
  };

  AegisGlobeCanvas.prototype._applyAtlasToScene = function () {
    if (this.mode !== "webgl" || !global.THREE || !this.scene) {
      if (this.informOverlay && this.informOverlay.layer !== "off") {
        this.setInformOverlay(this.informOverlay.data, this.informOverlay.layer);
      }
      return;
    }
    var THREE = global.THREE;

    // 1. Paint crisp continent land-fill (and optional INFORM choropleth) onto Earth CanvasTexture
    if (this.earthTexCtx && this.landPolygons.length > 0) {
      this._paintEarthTexture();
    }

    // 2. Add 3D vector coastline & country border LineSegments
    var addMeshLines = function (lines, radius, colorHex, opacity) {
      if (!lines || lines.length === 0) return;
      var pos = [];
      for (var i = 0; i < lines.length; i++) {
        var line = lines[i];
        for (var j = 1; j < line.length; j++) {
          var a = line[j - 1];
          var b = line[j];
          if (!Number.isFinite(a[0]) || !Number.isFinite(a[1]) || !Number.isFinite(b[0]) || !Number.isFinite(b[1])) {
            continue;
          }
          var p0 = latLonToVec3Array(a[1], a[0], radius);
          var p1 = latLonToVec3Array(b[1], b[0], radius);
          pos.push(p0[0], p0[1], p0[2], p1[0], p1[1], p1[2]);
        }
      }
      if (pos.length === 0) return;
      var geom = new THREE.BufferGeometry();
      geom.setAttribute("position", new THREE.Float32BufferAttribute(pos, 3));
      var mat = new THREE.LineBasicMaterial({ color: colorHex, transparent: true, opacity: opacity });
      this.scene.add(new THREE.LineSegments(geom, mat));
    }.bind(this);

    if (!this._bordersAdded) {
      addMeshLines(this.countrySegments, GLOBE_RADIUS * 1.0025, 0x244366, 0.72);
      addMeshLines(this.coastSegments, GLOBE_RADIUS * 1.0035, 0x38bdf8, 0.55);
      this._bordersAdded = true;
    }
  };

  AegisGlobeCanvas.prototype._bindEvents = function () {
    var self = this;
    var el = this.bgCanvas;

    if (this._eventsBoundFor === el) return;
    this._eventsBoundFor = el;

    if (!this._onResize) {
      this._onResize = function () { self._resizeCanvases(); };
      global.addEventListener("resize", this._onResize);
    }

    if (typeof ResizeObserver === "function" && !this._resizeObserver) {
      this._resizeObserver = new ResizeObserver(function () { self._resizeCanvases(); });
      this._resizeObserver.observe(this.container);
    }

    el.addEventListener("pointerdown", function (e) {
      self.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      self.isDragging = true;
      self.dragMoved = false;
      self.downPointer = { x: e.clientX, y: e.clientY };
      self.lastPointer = { x: e.clientX, y: e.clientY };
      self.lastPinchDist = null;
      if (el.setPointerCapture) {
        try { el.setPointerCapture(e.pointerId); } catch (_err) {}
      }
    });

    el.addEventListener("pointermove", function (e) {
      var rect = el.getBoundingClientRect();
      var localX = e.clientX - rect.left;
      var localY = e.clientY - rect.top;

      if (self.pointers.has(e.pointerId)) {
        self.pointers.set(e.pointerId, { x: e.clientX, y: e.clientY });
      }

      if (self.pointers.size === 2) {
        var pts = Array.from(self.pointers.values());
        var dist = Math.hypot(pts[0].x - pts[1].x, pts[0].y - pts[1].y);
        if (self.lastPinchDist !== null && self.lastPinchDist > 0) {
          var ratio = dist / self.lastPinchDist;
          self.targetZoom = clamp(self.targetZoom * ratio, 1.0, 6.5);
          self._notifyZoom();
        }
        self.lastPinchDist = dist;
        self.dragMoved = true;
        return;
      }

      if (self.isDragging && self.pointers.size === 1) {
        var dx = e.clientX - self.lastPointer.x;
        var dy = e.clientY - self.lastPointer.y;
        self.lastPointer = { x: e.clientX, y: e.clientY };
        if (Math.hypot(e.clientX - self.downPointer.x, e.clientY - self.downPointer.y) > 5) {
          self.dragMoved = true;
        }
        var sensitivity = (self.mode === "webgl" ? 0.24 : 0.26) / Math.max(0.7, self.curZoom);
        self.targetLon = wrapLon(self.targetLon - dx * sensitivity);
        self.targetLat = clamp(self.targetLat + dy * sensitivity, -80, 80);
        return;
      }

      // Hover hit test
      var hit = self._hitTest(localX, localY);
      self.hoveredItem = hit;
      el.style.cursor = hit ? "pointer" : "grab";
    });

    var finishPointer = function (e) {
      self.pointers.delete(e.pointerId);
      if (self.pointers.size < 2) {
        self.lastPinchDist = null;
      }
      if (self.isDragging && self.pointers.size === 0) {
        self.isDragging = false;
        if (!self.dragMoved) {
          var rect = el.getBoundingClientRect();
          self._handleTap(e.clientX - rect.left, e.clientY - rect.top);
        }
      }
    };

    el.addEventListener("pointerup", finishPointer);
    el.addEventListener("pointercancel", finishPointer);
    el.addEventListener("pointerleave", function () {
      self.hoveredItem = null;
    });

    el.addEventListener("wheel", function (e) {
      e.preventDefault();
      var delta = e.deltaY > 0 ? 0.86 : 1.16;
      self.targetZoom = clamp(self.targetZoom * delta, 1.0, 6.5);
      self._notifyZoom();
    }, { passive: false });

    el.addEventListener("dblclick", function (e) {
      var rect = el.getBoundingClientRect();
      var hit = self._hitTest(e.clientX - rect.left, e.clientY - rect.top);
      if (hit) {
        self.flyTo(hit.lat, hit.lon, clamp(self.targetZoom * 1.6, 1.8, 6.0));
      } else {
        self.zoomIn();
      }
    });
  };

  AegisGlobeCanvas.prototype._handleTap = function (x, y) {
    var hit = this._hitTest(x, y);
    if (!hit) return;

    if (hit.isCluster) {
      var nextZoom = clamp(Math.max(this.curZoom * 1.75, 2.5), 1.6, 5.5);
      this.flyTo(hit.lat, hit.lon, nextZoom);
      if (typeof this.options.onSelectCluster === "function") {
        this.options.onSelectCluster(hit);
      }
      return;
    }

    if (hit.hazard) {
      this.selectedHazardId = hit.hazard.id;
      if (typeof this.options.onSelectHazard === "function") {
        this.options.onSelectHazard(hit.hazard);
      }
    }
  };

  AegisGlobeCanvas.prototype._hitTest = function (x, y) {
    var best = null;
    var bestDist = Infinity;
    for (var i = this.projectedMarkers.length - 1; i >= 0; i--) {
      var m = this.projectedMarkers[i];
      if (!m.visible || !Number.isFinite(m.screenX) || !Number.isFinite(m.screenY)) continue;
      var radius = (m.radius || 10) + 8;
      var d = Math.hypot(x - m.screenX, y - m.screenY);
      if (d <= radius && d < bestDist) {
        bestDist = d;
        best = m;
      }
    }
    return best;
  };

  AegisGlobeCanvas.prototype._notifyZoom = function () {
    if (typeof this.options.onZoomChange === "function") {
      this.options.onZoomChange(this.getZoomState());
    }
  };

  AegisGlobeCanvas.prototype.setHazards = function (list) {
    var src = Array.isArray(list) ? list : [];
    var clean = [];
    for (var i = 0; i < src.length; i++) {
      var item = src[i];
      if (!item || typeof item !== "object") continue;
      var lat = Number(item.lat);
      var lon = Number(item.lon);
      if (!Number.isFinite(lat) || !Number.isFinite(lon)) continue;
      clean.push(Object.assign({}, item, {
        lat: clampLat(lat),
        lon: wrapLon(lon)
      }));
    }
    this.hazards = clean;
    this._recomputeClusters();
  };

  AegisGlobeCanvas.prototype.setUserLocation = function (lat, lon, radiusKm, extra) {
    var a = Number(lat);
    var o = Number(lon);
    if (!Number.isFinite(a) || !Number.isFinite(o)) {
      this.userLocation = null;
    } else {
      this.userLocation = Object.assign({
        lat: clampLat(a),
        lon: wrapLon(o),
        radiusKm: Math.max(5, Number(radiusKm || 100)),
        status: "SAFE"
      }, extra || {});
    }
    this._rebuild3DGpsRing();
  };

  AegisGlobeCanvas.prototype.setWatchlistLocations = function (list) {
    var src = Array.isArray(list) ? list : [];
    this.watchlistPins = src.filter(function (p) {
      return p && Number.isFinite(Number(p.lat)) && Number.isFinite(Number(p.lon));
    }).map(function (p) {
      return Object.assign({}, p, {
        lat: clampLat(p.lat),
        lon: wrapLon(p.lon)
      });
    });
  };

  AegisGlobeCanvas.prototype.selectHazard = function (id) {
    this.selectedHazardId = id || null;
  };

  AegisGlobeCanvas.prototype.flyTo = function (lat, lon, zoom) {
    if (Number.isFinite(Number(lat))) {
      this.targetLat = clamp(Number(lat), -80, 80);
    }
    if (Number.isFinite(Number(lon))) {
      this.targetLon = wrapLon(Number(lon));
    }
    if (Number.isFinite(Number(zoom))) {
      this.targetZoom = clamp(Number(zoom), 1.0, 6.5);
    }
    if (this.reducedMotion) {
      this.curLat = this.targetLat;
      this.curLon = this.targetLon;
      this.curZoom = this.targetZoom;
      this._recomputeClusters();
    }
    this._notifyZoom();
  };

  AegisGlobeCanvas.prototype.zoomIn = function () {
    this.targetZoom = clamp(this.targetZoom * 1.4, 1.0, 6.5);
    this._notifyZoom();
  };

  AegisGlobeCanvas.prototype.zoomOut = function () {
    this.targetZoom = clamp(this.targetZoom / 1.4, 1.0, 6.5);
    this._notifyZoom();
  };

  AegisGlobeCanvas.prototype.resetView = function () {
    this.flyTo(20, 25, 1.25);
  };

  AegisGlobeCanvas.prototype._clusterThresholdDeg = function (zoomVal) {
    var z = zoomVal || this.curZoom;
    if (z < 1.5) return 12.0;
    if (z < 2.2) return 5.5;
    if (z < 3.2) return 1.8;
    return 0;
  };

  AegisGlobeCanvas.prototype._recomputeClusters = function () {
    var list = this.hazards;
    if (!list || list.length === 0) {
      this.renderItems = [];
      return;
    }

    var cellDeg = this._clusterThresholdDeg(this.curZoom);
    if (cellDeg <= 0) {
      // Unclustered individual pins with jitter only for identical coords
      var coordCounts = Object.create(null);
      this.renderItems = list.map(function (ev) {
        var key = ev.lat.toFixed(2) + "," + ev.lon.toFixed(2);
        var idx = coordCounts[key] || 0;
        coordCounts[key] = idx + 1;
        var angle = idx * 2.39996;
        var offset = idx === 0 ? 0 : Math.min(0.45, 0.14 * Math.sqrt(idx));
        return {
          isCluster: false,
          id: ev.id,
          lat: clampLat(ev.lat + Math.sin(angle) * offset),
          lon: wrapLon(ev.lon + Math.cos(angle) * offset),
          severity: ev.severity,
          domain: ev.domain,
          hazard: ev
        };
      });
      return;
    }

    var buckets = new Map();
    var standalone = [];
    for (var i = 0; i < list.length; i++) {
      var ev = list[i];
      // Keep red alerts prominent above clusters once slightly zoomed in
      if (ev.severity === "red" && this.curZoom >= 1.45) {
        standalone.push({
          isCluster: false,
          id: ev.id,
          lat: ev.lat,
          lon: ev.lon,
          severity: ev.severity,
          domain: ev.domain,
          hazard: ev
        });
        continue;
      }

      var bLat = Math.floor((ev.lat + 90) / cellDeg);
      var bLon = Math.floor((wrapLon(ev.lon) + 180) / cellDeg);
      var key = bLat + ":" + bLon;
      var bucket = buckets.get(key);
      if (!bucket) {
        bucket = { items: [], sumLat: 0, sinLon: 0, cosLon: 0 };
        buckets.set(key, bucket);
      }
      bucket.items.push(ev);
      bucket.sumLat += ev.lat;
      var radLon = ev.lon * DEG2RAD;
      bucket.sinLon += Math.sin(radLon);
      bucket.cosLon += Math.cos(radLon);
    }

    var result = [];
    buckets.forEach(function (b) {
      if (b.items.length === 1) {
        var single = b.items[0];
        result.push({
          isCluster: false,
          id: single.id,
          lat: single.lat,
          lon: single.lon,
          severity: single.severity,
          domain: single.domain,
          hazard: single
        });
      } else {
        var topSev = "green";
        var topRank = 9;
        var natCount = 0;
        var nonNatCount = 0;
        var redCount = 0;
        for (var j = 0; j < b.items.length; j++) {
          var item = b.items[j];
          var r = SEVERITY_RANK[item.severity] !== undefined ? SEVERITY_RANK[item.severity] : 9;
          if (r < topRank) {
            topRank = r;
            topSev = item.severity;
          }
          if (item.domain === "natural") natCount++;
          else nonNatCount++;
          if (item.severity === "red") redCount++;
        }
        var avgLat = clampLat(b.sumLat / b.items.length);
        var avgLon = wrapLon(Math.atan2(b.sinLon, b.cosLon) * RAD2DEG);
        result.push({
          isCluster: true,
          id: "cluster-" + avgLat.toFixed(2) + "-" + avgLon.toFixed(2) + "-" + b.items.length,
          lat: avgLat,
          lon: avgLon,
          count: b.items.length,
          redCount: redCount,
          severity: topSev,
          domain: nonNatCount > natCount ? "non_natural" : "natural",
          items: b.items
        });
      }
    });

    this.renderItems = result.concat(standalone);
  };

  AegisGlobeCanvas.prototype._rebuild3DGpsRing = function () {
    if (this.mode !== "webgl" || !this.overlayGroup || !global.THREE) return;
    var THREE = global.THREE;

    while (this.overlayGroup.children.length > 0) {
      var child = this.overlayGroup.children.pop();
      if (child.geometry) child.geometry.dispose();
      if (child.material) child.material.dispose();
    }

    if (!this.userLocation) return;

    var lat0 = this.userLocation.lat * DEG2RAD;
    var lon0 = this.userLocation.lon * DEG2RAD;
    var angDist = clamp(this.userLocation.radiusKm / EARTH_RADIUS_KM, 0.004, Math.PI * 0.48);
    var colorHex = this.userLocation.status === "ALERT" ? 0xef4444 : 0x22d3ee;

    var pts = [];
    var segments = 72;
    for (var i = 0; i <= segments; i++) {
      var brng = (i / segments) * 2 * Math.PI;
      var sinLat = Math.sin(lat0) * Math.cos(angDist) + Math.cos(lat0) * Math.sin(angDist) * Math.cos(brng);
      var dstLat = Math.asin(clamp(sinLat, -1, 1));
      var dstLon = lon0 + Math.atan2(
        Math.sin(brng) * Math.sin(angDist) * Math.cos(lat0),
        Math.cos(angDist) - Math.sin(lat0) * Math.sin(dstLat)
      );
      var p = latLonToVec3Array(dstLat * RAD2DEG, wrapLon(dstLon * RAD2DEG), GLOBE_RADIUS * 1.007);
      pts.push(new THREE.Vector3(p[0], p[1], p[2]));
    }

    var ringGeom = new THREE.BufferGeometry().setFromPoints(pts);
    var ringMat = new THREE.LineBasicMaterial({ color: colorHex, transparent: true, opacity: 0.9 });
    this.overlayGroup.add(new THREE.LineLoop(ringGeom, ringMat));
  };

  AegisGlobeCanvas.prototype.projectLatLon = function (lat, lon) {
    var cLat = clampLat(lat);
    var wLon = wrapLon(lon);

    if (this.mode === "webgl" && this.camera && global.THREE) {
      var arr = latLonToVec3Array(cLat, wLon, GLOBE_RADIUS * 1.01);
      var vec = new global.THREE.Vector3(arr[0], arr[1], arr[2]);
      var surfNorm = vec.clone().normalize();
      var camDir = this.camera.position.clone().normalize();
      var facing = surfNorm.dot(camDir);
      var ndc = vec.clone().project(this.camera);
      var sx = (ndc.x * 0.5 + 0.5) * this.width;
      var sy = (-ndc.y * 0.5 + 0.5) * this.height;
      return {
        lat: cLat,
        lon: wLon,
        x: arr[0],
        y: arr[1],
        z: arr[2],
        screenX: Number.isFinite(sx) ? sx : 0,
        screenY: Number.isFinite(sy) ? sy : 0,
        visible: facing > 0.04 && Number.isFinite(sx) && Number.isFinite(sy)
      };
    }

    // 2D Equirectangular zoom-pan projection centered on (curLat, curLon)
    var scale = this.curZoom * (this.width / 360);
    var dLon = shortestLonDelta(this.curLon, wLon);
    var sx2 = this.width * 0.5 + dLon * scale;
    var sy2 = this.height * 0.5 - (cLat - this.curLat) * scale;
    var arr2 = latLonToVec3Array(cLat, wLon, GLOBE_RADIUS);
    return {
      lat: cLat,
      lon: wLon,
      x: arr2[0],
      y: arr2[1],
      z: arr2[2],
      screenX: Number.isFinite(sx2) ? sx2 : 0,
      screenY: Number.isFinite(sy2) ? sy2 : 0,
      visible: Number.isFinite(sx2) && Number.isFinite(sy2) && sx2 >= -36 && sx2 <= this.width + 36 && sy2 >= -36 && sy2 <= this.height + 36
    };
  };

  AegisGlobeCanvas.prototype.getProjectedMarkers = function () {
    return this.projectedMarkers.map(function (m) {
      return {
        id: m.id,
        lat: m.lat,
        lon: m.lon,
        screenX: m.screenX,
        screenY: m.screenY,
        visible: m.visible,
        isCluster: Boolean(m.isCluster),
        count: m.count || 1,
        severity: m.severity
      };
    });
  };

  AegisGlobeCanvas.prototype.getZoomState = function () {
    return {
      mode: this.mode,
      zoom: Math.round(this.curZoom * 100) / 100,
      targetZoom: Math.round(this.targetZoom * 100) / 100,
      centerLat: Math.round(this.curLat * 1000) / 1000,
      centerLon: Math.round(this.curLon * 1000) / 1000,
      hazardCount: this.hazards.length,
      renderCount: this.renderItems.length,
      clusterThresholdDeg: this._clusterThresholdDeg(this.curZoom)
    };
  };

  AegisGlobeCanvas.prototype._startLoop = function () {
    var self = this;
    var lastTime = Date.now();

    function frame() {
      if (self.destroyed) return;
      var now = Date.now();
      var dt = Math.min(0.05, (now - lastTime) / 1000);
      lastTime = now;
      self.pulsePhase = (self.pulsePhase + dt * 2.2) % (Math.PI * 2);

      // Smooth damped camera transitions
      var prevClusterCell = self._clusterThresholdDeg(self.curZoom);
      var damp = self.reducedMotion ? 1.0 : Math.min(1, dt * 8.5);
      self.curLat += (self.targetLat - self.curLat) * damp;
      self.curLon = wrapLon(self.curLon + shortestLonDelta(self.curLon, self.targetLon) * damp);
      self.curZoom += (self.targetZoom - self.curZoom) * damp;

      if (Math.abs(self._clusterThresholdDeg(self.curZoom) - prevClusterCell) > 0.01) {
        self._recomputeClusters();
      }

      if (self.mode === "webgl" && self.renderer && self.scene && self.camera) {
        var distance = GLOBE_RADIUS * (1.08 + 2.02 / Math.max(1.0, self.curZoom));
        var camArr = latLonToVec3Array(self.curLat, self.curLon, distance);
        self.camera.position.set(camArr[0], camArr[1], camArr[2]);
        self.camera.up.set(0, 1, 0);
        self.camera.lookAt(0, 0, 0);
        self.renderer.render(self.scene, self.camera);
      } else {
        self._render2DBackground();
      }

      self._renderOverlayMarkers();
      self.rafId = global.requestAnimationFrame(frame);
    }

    this.rafId = global.requestAnimationFrame(frame);
  };

  AegisGlobeCanvas.prototype._render2DBackground = function () {
    var ctx = this.bg2dCtx;
    if (!ctx) return;

    ctx.save();
    ctx.scale(this.dpr, this.dpr);
    ctx.fillStyle = "#070B12";
    ctx.fillRect(0, 0, this.width, this.height);

    var scale = this.curZoom * (this.width / 360);
    var cx = this.width * 0.5;
    var cy = this.height * 0.5;
    var worldOffsets = [-360, 0, 360];

    var toX = function (lon, offset) {
      return cx + (lon + offset - this.curLon) * scale;
    }.bind(this);
    var toY = function (lat) {
      return cy - (lat - this.curLat) * scale;
    }.bind(this);

    // Graticule grid
    ctx.strokeStyle = "rgba(30, 51, 82, 0.45)";
    ctx.lineWidth = 1;
    for (var lat = -60; lat <= 60; lat += 30) {
      var gy = toY(lat);
      if (gy >= 0 && gy <= this.height) {
        ctx.beginPath();
        ctx.moveTo(0, gy);
        ctx.lineTo(this.width, gy);
        ctx.stroke();
      }
    }
    for (var w = 0; w < worldOffsets.length; w++) {
      for (var lon = -180; lon <= 180; lon += 30) {
        var gx = toX(lon, worldOffsets[w]);
        if (gx >= 0 && gx <= this.width) {
          ctx.beginPath();
          ctx.moveTo(gx, 0);
          ctx.lineTo(gx, this.height);
          ctx.stroke();
        }
      }
    }

    // Landmasses & Optional INFORM Choropleth across wrapped worlds for seamless antimeridian continuity
    if (this.landPolygons.length > 0) {
      ctx.fillStyle = "#112136";
      for (var o = 0; o < worldOffsets.length; o++) {
        var off = worldOffsets[o];
        for (var i = 0; i < this.landPolygons.length; i++) {
          var ring = this.landPolygons[i];
          ctx.beginPath();
          for (var j = 0; j < ring.length; j++) {
            var x = toX(ring[j][0], off);
            var y = toY(ring[j][1]);
            if (j === 0 || Math.abs(ring[j][0] - ring[j - 1][0]) > 180) {
              ctx.moveTo(x, y);
            } else {
              ctx.lineTo(x, y);
            }
          }
          ctx.closePath();
          ctx.fill();
        }
      }
    }

    if (this.informOverlay && this.informOverlay.layer !== "off" && this.countryFeatures.length > 0) {
      var shaded2d = 0;
      for (var cfIdx = 0; cfIdx < this.countryFeatures.length; cfIdx++) {
        var cfItem = this.countryFeatures[cfIdx];
        var cfScore = this._resolveInformCountryScore(cfItem);
        if (cfScore === null) continue;
        shaded2d++;
        ctx.fillStyle = informScoreToColor(cfScore, 0.72);
        for (var ow = 0; ow < worldOffsets.length; ow++) {
          var offW = worldOffsets[ow];
          for (var rIdx = 0; rIdx < cfItem.rings.length; rIdx++) {
            var rPts = cfItem.rings[rIdx];
            ctx.beginPath();
            for (var pIdx = 0; pIdx < rPts.length; pIdx++) {
              var rx = toX(rPts[pIdx][0], offW);
              var ry = toY(rPts[pIdx][1]);
              if (pIdx === 0 || Math.abs(rPts[pIdx][0] - rPts[pIdx - 1][0]) > 180) {
                ctx.moveTo(rx, ry);
              } else {
                ctx.lineTo(rx, ry);
              }
            }
            ctx.closePath();
            ctx.fill();
          }
        }
      }
      this.informOverlay.shadedCountries = shaded2d;
    }

    if (this.coastSegments.length > 0) {
      ctx.strokeStyle = "rgba(56, 189, 248, 0.42)";
      ctx.lineWidth = 1;
      for (var o2 = 0; o2 < worldOffsets.length; o2++) {
        var off2 = worldOffsets[o2];
        ctx.beginPath();
        for (var c = 0; c < this.coastSegments.length; c++) {
          var seg = this.coastSegments[c];
          for (var k = 0; k < seg.length; k++) {
            var sx = toX(seg[k][0], off2);
            var sy = toY(seg[k][1]);
            if (k === 0 || Math.abs(seg[k][0] - seg[k - 1][0]) > 180) {
              ctx.moveTo(sx, sy);
            } else {
              ctx.lineTo(sx, sy);
            }
          }
        }
        ctx.stroke();
      }
    }

    // 2D GPS Danger Radius Ring
    if (this.userLocation) {
      var uProj = this.projectLatLon(this.userLocation.lat, this.userLocation.lon);
      var kmPerDeg = 111.32 * Math.max(0.25, Math.cos(this.userLocation.lat * DEG2RAD));
      var rPx = Math.max(12, (this.userLocation.radiusKm / kmPerDeg) * scale);
      var ringColor = this.userLocation.status === "ALERT" ? "rgba(239, 68, 68, 0.85)" : "rgba(34, 211, 238, 0.75)";
      var fillColor = this.userLocation.status === "ALERT" ? "rgba(239, 68, 68, 0.14)" : "rgba(34, 211, 238, 0.10)";
      ctx.beginPath();
      ctx.arc(uProj.screenX, uProj.screenY, rPx, 0, Math.PI * 2);
      ctx.fillStyle = fillColor;
      ctx.fill();
      ctx.strokeStyle = ringColor;
      ctx.lineWidth = 1.75;
      ctx.stroke();
    }

    ctx.restore();
  };

  AegisGlobeCanvas.prototype._renderOverlayMarkers = function () {
    var ctx = this.overlayCtx;
    if (!ctx) return;

    ctx.clearRect(0, 0, this.overlayCanvas.width, this.overlayCanvas.height);
    ctx.save();
    ctx.scale(this.dpr, this.dpr);

    var pulse = this.reducedMotion ? 0.5 : (0.5 + 0.5 * Math.sin(this.pulsePhase));
    var projected = [];

    // Draw watchlist family pins subtly beneath hazard beacons
    for (var w = 0; w < this.watchlistPins.length; w++) {
      var wp = this.watchlistPins[w];
      var wPos = this.projectLatLon(wp.lat, wp.lon);
      if (!wPos.visible) continue;
      ctx.save();
      ctx.beginPath();
      ctx.arc(wPos.screenX, wPos.screenY, 5, 0, Math.PI * 2);
      ctx.fillStyle = "rgba(34, 197, 94, 0.25)";
      ctx.fill();
      ctx.strokeStyle = "#22C55E";
      ctx.lineWidth = 1.5;
      ctx.stroke();
      ctx.font = "600 10px system-ui, -apple-system, sans-serif";
      ctx.fillStyle = "rgba(226, 232, 240, 0.78)";
      ctx.fillText(wp.name || "Watchlist", wPos.screenX + 8, wPos.screenY + 3);
      ctx.restore();
    }

    // Draw clusters & individual hazard pins
    for (var i = 0; i < this.renderItems.length; i++) {
      var item = this.renderItems[i];
      var proj = this.projectLatLon(item.lat, item.lon);
      if (!proj.visible) continue;

      var sx = proj.screenX;
      var sy = proj.screenY;
      var sevColor = SEVERITY_COLORS[item.severity] || SEVERITY_COLORS.green;
      var domColor = DOMAIN_COLORS[item.domain] || DOMAIN_COLORS.natural;
      var isSelected = !item.isCluster && item.hazard && item.hazard.id === this.selectedHazardId;

      if (item.isCluster) {
        var r = Math.min(24, 11 + Math.log2(item.count) * 2.5);
        if (item.severity === "red" || item.redCount > 0) {
          ctx.beginPath();
          ctx.arc(sx, sy, r + 5 + pulse * 6, 0, Math.PI * 2);
          ctx.strokeStyle = "rgba(239, 68, 68, " + (0.65 - pulse * 0.45) + ")";
          ctx.lineWidth = 2;
          ctx.stroke();
        }
        ctx.beginPath();
        ctx.arc(sx, sy, r, 0, Math.PI * 2);
        ctx.fillStyle = "rgba(13, 20, 32, 0.90)";
        ctx.fill();
        ctx.strokeStyle = sevColor;
        ctx.lineWidth = 2.2;
        ctx.stroke();

        ctx.fillStyle = "#F8FAFC";
        ctx.font = "700 11px ui-monospace, Consolas, monospace";
        ctx.textAlign = "center";
        ctx.textBaseline = "middle";
        ctx.fillText(String(item.count), sx, sy + 0.5);

        projected.push(Object.assign({}, item, { screenX: sx, screenY: sy, visible: true, radius: r }));
      } else {
        var pinR = item.severity === "red" ? 6.8 : (item.severity === "orange" ? 5.6 : 4.5);

        if (item.severity === "red" || isSelected) {
          ctx.beginPath();
          ctx.arc(sx, sy, pinR + 4 + pulse * 7, 0, Math.PI * 2);
          ctx.strokeStyle = isSelected ? "#FFFFFF" : "rgba(239, 68, 68, " + (0.75 - pulse * 0.5) + ")";
          ctx.lineWidth = isSelected ? 2 : 1.6;
          ctx.stroke();
        }

        if (item.domain === "non_natural") {
          // Diamond beacon for Non-Natural / Technological hazards
          ctx.save();
          ctx.translate(sx, sy);
          ctx.rotate(Math.PI / 4);
          var side = pinR * 1.6;
          ctx.fillStyle = sevColor;
          ctx.strokeStyle = domColor;
          ctx.lineWidth = 1.8;
          ctx.fillRect(-side / 2, -side / 2, side, side);
          ctx.strokeRect(-side / 2, -side / 2, side, side);
          ctx.restore();
        } else {
          // Circle beacon for Natural hazards
          ctx.beginPath();
          ctx.arc(sx, sy, pinR, 0, Math.PI * 2);
          ctx.fillStyle = sevColor;
          ctx.fill();
          ctx.strokeStyle = domColor;
          ctx.lineWidth = 1.6;
          ctx.stroke();
        }

        projected.push(Object.assign({}, item, { screenX: sx, screenY: sy, visible: true, radius: pinR + 3 }));
      }
    }

    // Draw Live / Simulated GPS Beacon on top
    if (this.userLocation) {
      var uPos = this.projectLatLon(this.userLocation.lat, this.userLocation.lon);
      if (uPos.visible) {
        var gpsColor = this.userLocation.status === "ALERT" ? "#EF4444" : "#22D3EE";
        ctx.beginPath();
        ctx.arc(uPos.screenX, uPos.screenY, 10 + pulse * 10, 0, Math.PI * 2);
        ctx.strokeStyle = gpsColor;
        ctx.lineWidth = 2;
        ctx.stroke();

        ctx.beginPath();
        ctx.arc(uPos.screenX, uPos.screenY, 6, 0, Math.PI * 2);
        ctx.fillStyle = "#FFFFFF";
        ctx.fill();
        ctx.strokeStyle = gpsColor;
        ctx.lineWidth = 2.5;
        ctx.stroke();

        ctx.font = "700 10px ui-monospace, Consolas, monospace";
        ctx.textAlign = "left";
        ctx.fillStyle = "#F8FAFC";
        ctx.fillText(this.userLocation.label || "GPS", uPos.screenX + 10, uPos.screenY - 6);
      }
    }

    // Hover Tooltip
    if (this.hoveredItem && Number.isFinite(this.hoveredItem.screenX)) {
      var h = this.hoveredItem;
      var label = h.isCluster
        ? (h.count + " hazards (" + h.severity.toUpperCase() + ")")
        : ((h.hazard ? h.hazard.title : "Hazard"));
      if (label.length > 48) label = label.slice(0, 45) + "...";
      ctx.font = "600 11px system-ui, -apple-system, sans-serif";
      var tw = ctx.measureText(label).width + 16;
      var tx = clamp(h.screenX + 12, 8, Math.max(8, this.width - tw - 8));
      var ty = clamp(h.screenY - 28, 8, Math.max(8, this.height - 32));
      ctx.fillStyle = "rgba(7, 11, 18, 0.94)";
      ctx.strokeStyle = "#334155";
      ctx.lineWidth = 1;
      ctx.fillRect(tx, ty, tw, 24);
      ctx.strokeRect(tx, ty, tw, 24);
      ctx.fillStyle = "#F8FAFC";
      ctx.textAlign = "left";
      ctx.textBaseline = "middle";
      ctx.fillText(label, tx + 8, ty + 12);
    }

    ctx.restore();
    this.projectedMarkers = projected;
  };

  AegisGlobeCanvas.prototype.destroy = function () {
    this.destroyed = true;
    if (this.rafId !== null) {
      global.cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
    if (this._onResize) {
      global.removeEventListener("resize", this._onResize);
    }
    if (this._resizeObserver) {
      this._resizeObserver.disconnect();
    }
    if (this.renderer) {
      try { this.renderer.dispose(); } catch (_e) {}
    }
  };

  global.AegisGlobeCanvas = AegisGlobeCanvas;
})(window);
