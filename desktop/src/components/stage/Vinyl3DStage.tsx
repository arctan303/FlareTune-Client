import React, { useEffect, useRef, useState } from 'react';
import * as THREE from 'three';
import { fftBuffer } from '../../lib/fftBuffer';
import { buildWordSweepGradient, computeLyricsFrame, type LyricsFrame } from '../../lib/lyricsEngine';
import { resolveMediaUrl, type CoverPalette } from '../../lib/media';
import { usePlayerStore } from '../../stores/playerStore';
import { InterludeDots } from './InterludeDots';

interface Vinyl3DStageProps {
  isActive: boolean;
}

let cachedVinylTextures: {
  bumpMap: THREE.CanvasTexture;
  roughnessMap: THREE.CanvasTexture;
} | null = null;

/**
 * Generates (and caches at module scope) procedural concentric micro-grooves bump & roughness textures.
 */
function getOrCreateVinylGrooveTextures(): {
  bumpMap: THREE.CanvasTexture;
  roughnessMap: THREE.CanvasTexture;
} {
  if (cachedVinylTextures) return cachedVinylTextures;
  const size = 512;
  const center = size / 2;

  const bumpCanvas = document.createElement('canvas');
  bumpCanvas.width = size;
  bumpCanvas.height = size;
  const bCtx = bumpCanvas.getContext('2d')!;
  bCtx.fillStyle = '#808080';
  bCtx.fillRect(0, 0, size, size);

  const roughCanvas = document.createElement('canvas');
  roughCanvas.width = size;
  roughCanvas.height = size;
  const rCtx = roughCanvas.getContext('2d')!;
  rCtx.fillStyle = '#383838';
  rCtx.fillRect(0, 0, size, size);

  // Subtle radial anisotropic reflection bands
  for (let a = 0; a < 360; a += 3) {
    const rad = (a * Math.PI) / 180;
    const wave = 0.5 + 0.5 * Math.cos(rad * 2 - 0.6);
    const val = Math.round(42 + wave * 34);
    rCtx.strokeStyle = `rgba(${val},${val},${val},0.16)`;
    rCtx.lineWidth = 6;
    rCtx.beginPath();
    rCtx.moveTo(center, center);
    rCtx.lineTo(center + Math.cos(rad) * center, center + Math.sin(rad) * center);
    rCtx.stroke();
  }

  // Concentric micro-grooves between inner label radius and outer rim
  const innerR = size * 0.185;
  const outerR = size * 0.488;
  for (let r = innerR; r < outerR; r += 1.8) {
    const isBandGap =
      Math.abs(r - size * 0.28) < 1.6 ||
      Math.abs(r - size * 0.37) < 1.6 ||
      Math.abs(r - size * 0.44) < 1.2;
    const shade = isBandGap ? 210 : 108 + Math.round(Math.sin(r * 2.3) * 32);
    bCtx.strokeStyle = `rgb(${shade},${shade},${shade})`;
    bCtx.lineWidth = isBandGap ? 1.5 : 0.85;
    bCtx.beginPath();
    bCtx.arc(center, center, r, 0, Math.PI * 2);
    bCtx.stroke();
  }

  const bumpMap = new THREE.CanvasTexture(bumpCanvas);
  bumpMap.anisotropy = 4;
  const roughnessMap = new THREE.CanvasTexture(roughCanvas);
  roughnessMap.anisotropy = 4;
  cachedVinylTextures = { bumpMap, roughnessMap };
  return cachedVinylTextures;
}

function createFallbackLabelTexture(title: string, artist: string, palette: CoverPalette): THREE.CanvasTexture {
  const size = 512;
  const canvas = document.createElement('canvas');
  canvas.width = size;
  canvas.height = size;
  const ctx = canvas.getContext('2d')!;
  const [c0, c1] = palette;

  const grad = ctx.createRadialGradient(size * 0.35, size * 0.35, 20, size / 2, size / 2, size / 2);
  grad.addColorStop(0, `rgb(${c0[0]},${c0[1]},${c0[2]})`);
  grad.addColorStop(1, `rgb(${c1[0]},${c1[1]},${c1[2]})`);
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, size, size);

  ctx.strokeStyle = 'rgba(255,255,255,0.22)';
  ctx.lineWidth = 4;
  ctx.beginPath();
  ctx.arc(size / 2, size / 2, size * 0.44, 0, Math.PI * 2);
  ctx.stroke();

  ctx.fillStyle = 'rgba(255,255,255,0.9)';
  ctx.font = '600 26px "Segoe UI", sans-serif';
  ctx.textAlign = 'center';
  ctx.fillText(title.slice(0, 18), size / 2, size * 0.36);

  ctx.fillStyle = 'rgba(255,255,255,0.65)';
  ctx.font = '400 18px "Segoe UI", sans-serif';
  ctx.fillText(artist.slice(0, 22), size / 2, size * 0.68);

  const tex = new THREE.CanvasTexture(canvas);
  tex.colorSpace = THREE.SRGBColorSpace;
  return tex;
}

export const Vinyl3DStage = React.memo(function Vinyl3DStage({ isActive }: Vinyl3DStageProps) {
  const track = usePlayerStore((s) => s.track);
  const status = usePlayerStore((s) => s.status);
  const lyrics = usePlayerStore((s) => s.lyrics);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const showLyricInterludes = usePlayerStore((s) => s.preferences.showLyricInterludes !== false);
  const palette = usePlayerStore((s) => s.palette);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const mountRef = useRef<HTMLDivElement | null>(null);
  const isActiveRef = useRef(isActive);
  isActiveRef.current = isActive;

  const statusRef = useRef(status);
  statusRef.current = status;

  const paletteRef = useRef(palette);
  paletteRef.current = palette;

  const labelMatRef = useRef<THREE.MeshStandardMaterial | null>(null);
  const rimLightRef = useRef<THREE.PointLight | null>(null);
  const glowMatRef = useRef<THREE.MeshBasicMaterial | null>(null);
  const spectrumMatRef = useRef<THREE.MeshStandardMaterial | null>(null);
  const activeCoverTexRef = useRef<THREE.Texture | null>(null);

  const [lyricFrame, setLyricFrame] = useState<LyricsFrame>(() =>
    computeLyricsFrame(lyrics, getInterpolatedPositionSec())
  );

  // Update center label texture when track cover changes
  useEffect(() => {
    const labelMat = labelMatRef.current;
    if (!labelMat) return;

    let cancelled = false;
    const coverUrl = resolveMediaUrl(track?.coverUrl);
    const title = track?.displayTitle || track?.title || 'FlareTune';
    const artist = track?.artist || '';

    const applyTexture = (tex: THREE.Texture) => {
      if (cancelled) {
        tex.dispose();
        return;
      }
      if (activeCoverTexRef.current) {
        activeCoverTexRef.current.dispose();
      }
      activeCoverTexRef.current = tex;
      labelMat.map = tex;
      labelMat.needsUpdate = true;
    };

    const fallback = createFallbackLabelTexture(title, artist, paletteRef.current);
    applyTexture(fallback);

    if (coverUrl) {
      const loader = new THREE.TextureLoader();
      loader.setCrossOrigin('anonymous');
      loader.load(
        coverUrl,
        (loaded) => {
          loaded.colorSpace = THREE.SRGBColorSpace;
          loaded.anisotropy = 4;
          applyTexture(loaded);
        },
        undefined,
        () => {
          // Keep fallback texture on error
        }
      );
    }

    return () => {
      cancelled = true;
    };
  }, [track?.id, track?.coverUrl, track?.title, track?.displayTitle, track?.artist]);

  // Update studio lighting tint when cover palette changes
  useEffect(() => {
    const [c0] = palette;
    const tint = new THREE.Color(c0[0] / 255, c0[1] / 255, c0[2] / 255).lerp(
      new THREE.Color(0xffffff),
      0.22
    );
    if (rimLightRef.current) {
      rimLightRef.current.color.copy(tint);
    }
    if (glowMatRef.current) {
      glowMatRef.current.color.copy(tint);
    }
    if (spectrumMatRef.current) {
      spectrumMatRef.current.color.copy(tint);
      spectrumMatRef.current.emissive.copy(tint);
    }
  }, [palette]);

  // Build & manage Three.js WebGL2 scene with strict power-saving loop & full disposal
  useEffect(() => {
    const container = mountRef.current;
    if (!container) return;

    const scene = new THREE.Scene();

    const width = container.clientWidth || window.innerWidth;
    const height = container.clientHeight || window.innerHeight;

    const camera = new THREE.PerspectiveCamera(34, width / height, 0.1, 100);
    camera.position.set(0, 4.7, 5.2);
    camera.lookAt(0, -0.15, 0);

    const renderer = new THREE.WebGLRenderer({
      antialias: true,
      alpha: true,
      powerPreference: 'high-performance',
    });
    renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
    renderer.setSize(width, height);
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.1;
    renderer.shadowMap.enabled = true;
    renderer.shadowMap.type = THREE.PCFSoftShadowMap;
    container.appendChild(renderer.domElement);

    // Studio lighting: refined warm key + palette rim + gentle ambient
    const hemiLight = new THREE.HemisphereLight(0xd8deeb, 0x14161c, 0.85);
    scene.add(hemiLight);

    const keyLight = new THREE.DirectionalLight(0xfff4e6, 1.9);
    keyLight.position.set(3.5, 6.2, 3.8);
    keyLight.castShadow = true;
    keyLight.shadow.mapSize.width = 1024;
    keyLight.shadow.mapSize.height = 1024;
    scene.add(keyLight);

    const [c0] = paletteRef.current;
    const initialTint = new THREE.Color(c0[0] / 255, c0[1] / 255, c0[2] / 255).lerp(
      new THREE.Color(0xffffff),
      0.22
    );

    const rimLight = new THREE.PointLight(initialTint, 4.5, 16, 1.4);
    rimLight.position.set(-3.8, 2.8, -2.6);
    scene.add(rimLight);
    rimLightRef.current = rimLight;

    const fillLight = new THREE.PointLight(0x8899bb, 1.6, 14, 1.6);
    fillLight.position.set(3.2, 1.8, -3.5);
    scene.add(fillLight);

    // Turntable root group (slightly tilted for studio hero framing)
    const turntableGroup = new THREE.Group();
    turntableGroup.position.set(0, -0.15, 0);
    scene.add(turntableGroup);

    // Matte dark aluminum platter base
    const platterGeo = new THREE.CylinderGeometry(2.12, 2.18, 0.16, 72);
    const platterMat = new THREE.MeshStandardMaterial({
      color: 0x17191f,
      metalness: 0.72,
      roughness: 0.36,
    });
    const platter = new THREE.Mesh(platterGeo, platterMat);
    platter.position.y = -0.11;
    platter.receiveShadow = true;
    turntableGroup.add(platter);

    // Subtle bass-reactive halo ring beneath platter
    const glowGeo = new THREE.RingGeometry(2.14, 2.48, 72);
    const glowMat = new THREE.MeshBasicMaterial({
      color: initialTint,
      transparent: true,
      opacity: 0.22,
      side: THREE.DoubleSide,
      blending: THREE.AdditiveBlending,
      depthWrite: false,
    });
    const glowRing = new THREE.Mesh(glowGeo, glowMat);
    glowRing.rotation.x = -Math.PI / 2;
    glowRing.position.y = -0.18;
    turntableGroup.add(glowRing);
    glowMatRef.current = glowMat;

    // Rotating Vinyl Assembly
    const vinylGroup = new THREE.Group();
    turntableGroup.add(vinylGroup);

    const { bumpMap, roughnessMap } = getOrCreateVinylGrooveTextures();

    const vinylGeo = new THREE.CylinderGeometry(2.02, 2.02, 0.036, 96);
    const vinylMat = new THREE.MeshPhysicalMaterial({
      color: 0x0d0e12,
      metalness: 0.18,
      roughness: 0.32,
      roughnessMap,
      bumpMap,
      bumpScale: 0.015,
      clearcoat: 0.78,
      clearcoatRoughness: 0.18,
    });
    const vinylMesh = new THREE.Mesh(vinylGeo, vinylMat);
    vinylMesh.castShadow = true;
    vinylMesh.receiveShadow = true;
    vinylGroup.add(vinylMesh);

    // Center album cover label
    const labelGeo = new THREE.CylinderGeometry(0.74, 0.74, 0.04, 64);
    const labelMat = new THREE.MeshStandardMaterial({
      color: 0xffffff,
      roughness: 0.55,
      metalness: 0.05,
    });
    const labelMesh = new THREE.Mesh(labelGeo, labelMat);
    labelMesh.position.y = 0.002;
    vinylGroup.add(labelMesh);
    labelMatRef.current = labelMat;

    // Center metallic spindle
    const spindleGeo = new THREE.CylinderGeometry(0.045, 0.045, 0.14, 24);
    const spindleMat = new THREE.MeshStandardMaterial({
      color: 0xd4d8e0,
      metalness: 0.92,
      roughness: 0.16,
    });
    const spindle = new THREE.Mesh(spindleGeo, spindleMat);
    spindle.position.y = 0.05;
    turntableGroup.add(spindle);

    // Articulated Metallic Tonearm Assembly
    const tonearmPivot = new THREE.Group();
    tonearmPivot.position.set(2.38, 0.14, -1.25);
    turntableGroup.add(tonearmPivot);

    const brushedMetal = new THREE.MeshStandardMaterial({
      color: 0xc5cad4,
      metalness: 0.88,
      roughness: 0.24,
    });
    const darkMetal = new THREE.MeshStandardMaterial({
      color: 0x22252d,
      metalness: 0.7,
      roughness: 0.35,
    });

    // Gimbal base cylinder
    const baseMesh = new THREE.Mesh(new THREE.CylinderGeometry(0.28, 0.32, 0.28, 32), darkMetal);
    baseMesh.position.y = -0.1;
    tonearmPivot.add(baseMesh);

    const gimbalRing = new THREE.Mesh(new THREE.CylinderGeometry(0.16, 0.16, 0.2, 24), brushedMetal);
    gimbalRing.position.y = 0.08;
    tonearmPivot.add(gimbalRing);

    // Pitch-able arm sub-group (lifts when paused, lowers onto record when playing)
    const tonearmLiftGroup = new THREE.Group();
    tonearmLiftGroup.position.y = 0.12;
    tonearmPivot.add(tonearmLiftGroup);

    // Counterweight behind pivot
    const counterweight = new THREE.Mesh(new THREE.CylinderGeometry(0.11, 0.11, 0.28, 24), darkMetal);
    counterweight.rotation.x = Math.PI / 2;
    counterweight.position.set(0, 0, -0.36);
    tonearmLiftGroup.add(counterweight);

    // Main arm tube
    const armTube = new THREE.Mesh(new THREE.CylinderGeometry(0.026, 0.026, 2.38, 16), brushedMetal);
    armTube.rotation.x = Math.PI / 2;
    armTube.position.set(0, 0, 1.0);
    tonearmLiftGroup.add(armTube);

    // Angled headshell & cartridge
    const headshellGroup = new THREE.Group();
    headshellGroup.position.set(-0.08, -0.02, 2.24);
    headshellGroup.rotation.y = 0.38;
    tonearmLiftGroup.add(headshellGroup);

    const headshell = new THREE.Mesh(new THREE.BoxGeometry(0.14, 0.06, 0.34), darkMetal);
    headshellGroup.add(headshell);

    const stylus = new THREE.Mesh(new THREE.ConeGeometry(0.025, 0.09, 8), brushedMetal);
    stylus.rotation.x = Math.PI;
    stylus.position.set(0, -0.06, 0.08);
    headshellGroup.add(stylus);

    // 64-bar 3D Surrounding FFT Spectrum Halo Ring (InstancedMesh)
    const BAR_COUNT = 64;
    const barGeo = new THREE.BoxGeometry(0.045, 1, 0.085);
    barGeo.translate(0, 0.5, 0); // Pivot at bottom so scale.y grows upward
    const spectrumMat = new THREE.MeshStandardMaterial({
      color: initialTint,
      emissive: initialTint,
      emissiveIntensity: 0.42,
      metalness: 0.4,
      roughness: 0.3,
      transparent: true,
      opacity: 0.84,
    });
    spectrumMatRef.current = spectrumMat;

    const spectrumInstanced = new THREE.InstancedMesh(barGeo, spectrumMat, BAR_COUNT);
    turntableGroup.add(spectrumInstanced);

    const barDummy = new THREE.Object3D();
    const smoothBins = new Float32Array(BAR_COUNT);
    const haloRadius = 2.68;

    // Initialize bar positions
    for (let i = 0; i < BAR_COUNT; i++) {
      const angle = (i / BAR_COUNT) * Math.PI * 2;
      barDummy.position.set(Math.cos(angle) * haloRadius, -0.14, Math.sin(angle) * haloRadius);
      barDummy.rotation.set(0, -angle + Math.PI / 2, 0);
      barDummy.scale.set(1, 0.04, 1);
      barDummy.updateMatrix();
      spectrumInstanced.setMatrixAt(i, barDummy.matrix);
    }
    spectrumInstanced.instanceMatrix.needsUpdate = true;

    // Trigger initial cover texture load now that labelMatRef is ready
    const initTrack = usePlayerStore.getState().track;
    if (initTrack) {
      const fallback = createFallbackLabelTexture(
        initTrack.displayTitle || initTrack.title,
        initTrack.artist || '',
        paletteRef.current
      );
      activeCoverTexRef.current = fallback;
      labelMat.map = fallback;
      labelMat.needsUpdate = true;

      const resolved = resolveMediaUrl(initTrack.coverUrl);
      if (resolved) {
        const loader = new THREE.TextureLoader();
        loader.setCrossOrigin('anonymous');
        loader.load(resolved, (loaded) => {
          loaded.colorSpace = THREE.SRGBColorSpace;
          loaded.anisotropy = 4;
          if (activeCoverTexRef.current) activeCoverTexRef.current.dispose();
          activeCoverTexRef.current = loaded;
          labelMat.map = loaded;
          labelMat.needsUpdate = true;
        });
      }
    }

    // Mouse micro-parallax tracking
    const pointer = { x: 0, y: 0, smoothX: 0, smoothY: 0 };
    const onPointerMove = (e: PointerEvent) => {
      pointer.x = (e.clientX / window.innerWidth - 0.5) * 2;
      pointer.y = (e.clientY / window.innerHeight - 0.5) * 2;
    };
    window.addEventListener('pointermove', onPointerMove, { passive: true });

    const onResize = () => {
      if (!container) return;
      const w = container.clientWidth || window.innerWidth;
      const h = container.clientHeight || window.innerHeight;
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    };
    window.addEventListener('resize', onResize);

    // Animation state
    let rafId: number | null = null;
    let lastNow = performance.now();
    let spinSpeed = 0; // rad/s (33.33 RPM ≈ 3.49 rad/s, slowed visually to elegant ~1.35 rad/s)
    let armYaw = -0.18; // parked angle
    let armPitch = -0.14; // lifted angle
    let smoothBass = 0;
    let smoothBeat = 0;
    let lastLyricSig = '';

    const animate = (now: number) => {
      if (!isActiveRef.current) {
        rafId = null;
        return;
      }

      const dt = Math.min(0.05, Math.max(0.001, (now - lastNow) / 1000));
      lastNow = now;

      const playing = statusRef.current === 'playing';
      const state = usePlayerStore.getState();
      const posSec = state.getInterpolatedPositionSec();
      const durSec = state.durationSec || state.track?.duration || 1;
      const trackRatio = Math.max(0, Math.min(1, posSec / Math.max(1, durSec)));

      // Smooth vinyl rotation with physical inertia
      const targetSpin = playing ? 1.35 : 0;
      spinSpeed += (targetSpin - spinSpeed) * Math.min(1, dt * 3.2);
      vinylGroup.rotation.y -= spinSpeed * dt;

      // Smooth tonearm pivot (onto record + tracks progress inward) & lift
      const targetYaw = playing ? 0.36 + trackRatio * 0.24 : -0.18;
      const targetPitch = playing ? 0.025 : -0.14;
      armYaw += (targetYaw - armYaw) * Math.min(1, dt * 4.5);
      armPitch += (targetPitch - armPitch) * Math.min(1, dt * 5.2);
      tonearmPivot.rotation.y = armYaw;
      tonearmLiftGroup.rotation.x = armPitch;

      // FFT spectrum ring & bass glow
      const targetBass = playing && fftBuffer.active ? fftBuffer.bass : 0;
      const targetBeat = playing && fftBuffer.active ? fftBuffer.beat : 0;
      smoothBass += (targetBass - smoothBass) * Math.min(1, dt * 9);
      smoothBeat += (targetBeat - smoothBeat) * Math.min(1, dt * 12);

      glowMat.opacity = 0.14 + smoothBass * 0.28 + smoothBeat * 0.16;
      const glowScale = 1 + smoothBass * 0.05 + smoothBeat * 0.035;
      glowRing.scale.set(glowScale, glowScale, 1);
      rimLight.intensity = 4.2 + smoothBass * 2.4 + smoothBeat * 1.6;

      for (let i = 0; i < BAR_COUNT; i++) {
        const raw = playing && fftBuffer.active ? fftBuffer.bins[i] : 0;
        const rate = raw > smoothBins[i] ? 18 : 7;
        smoothBins[i] += (raw - smoothBins[i]) * Math.min(1, dt * rate);
        const h = 0.04 + smoothBins[i] * 0.72;
        const angle = (i / BAR_COUNT) * Math.PI * 2;
        barDummy.position.set(Math.cos(angle) * haloRadius, -0.14, Math.sin(angle) * haloRadius);
        barDummy.rotation.set(0, -angle + Math.PI / 2, 0);
        barDummy.scale.set(1, h, 1);
        barDummy.updateMatrix();
        spectrumInstanced.setMatrixAt(i, barDummy.matrix);
      }
      spectrumInstanced.instanceMatrix.needsUpdate = true;

      // Subtle mouse micro-parallax camera
      pointer.smoothX += (pointer.x - pointer.smoothX) * Math.min(1, dt * 4);
      pointer.smoothY += (pointer.y - pointer.smoothY) * Math.min(1, dt * 4);
      camera.position.x = pointer.smoothX * 0.55;
      camera.position.y = 4.7 - pointer.smoothY * 0.35;
      camera.position.z = 5.2;
      camera.lookAt(0, -0.12, 0);

      renderer.render(scene, camera);

      // Update floating bottom lyric line
      const nextFrame = computeLyricsFrame(state.lyrics, posSec);
      const sig = `${nextFrame.lineIndex}|${nextFrame.activeWordIndex}|${Math.round(
        nextFrame.wordProgress * 50
      )}|${nextFrame.isInterlude ? Math.round(nextFrame.interludeProgress * 50) : -1}`;
      if (sig !== lastLyricSig) {
        lastLyricSig = sig;
        setLyricFrame(nextFrame);
      }

      rafId = requestAnimationFrame(animate);
    };

    // Start render loop only if active; if inactive, render a single crisp static frame
    if (isActiveRef.current) {
      rafId = requestAnimationFrame(animate);
    } else {
      renderer.render(scene, camera);
    }

    // Watch visibility/active toggles via polling-free effect bridge stored on container
    const startLoop = () => {
      if (rafId === null && isActiveRef.current) {
        lastNow = performance.now();
        rafId = requestAnimationFrame(animate);
      }
    };
    const stopLoop = () => {
      if (rafId !== null) {
        cancelAnimationFrame(rafId);
        rafId = null;
      }
    };
    (container as HTMLDivElement & { __ftStart?: () => void; __ftStop?: () => void }).__ftStart =
      startLoop;
    (container as HTMLDivElement & { __ftStart?: () => void; __ftStop?: () => void }).__ftStop =
      stopLoop;

    return () => {
      stopLoop();
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('resize', onResize);

      // Thorough Three.js GPU resource disposal to prevent VRAM leaks
      scene.traverse((obj) => {
        if (obj instanceof THREE.Mesh || obj instanceof THREE.InstancedMesh) {
          obj.geometry?.dispose();
          const mats = Array.isArray(obj.material) ? obj.material : [obj.material];
          for (const m of mats) {
            if (!m) continue;
            const std = m as THREE.MeshStandardMaterial;
            std.map?.dispose();
            // Do NOT dispose shared module-cached vinyl groove textures
            if (std.bumpMap && std.bumpMap !== cachedVinylTextures?.bumpMap) {
              std.bumpMap.dispose();
            }
            if (std.roughnessMap && std.roughnessMap !== cachedVinylTextures?.roughnessMap) {
              std.roughnessMap.dispose();
            }
            m.dispose();
          }
        }
      });

      if (activeCoverTexRef.current) {
        activeCoverTexRef.current.dispose();
        activeCoverTexRef.current = null;
      }
      labelMatRef.current = null;
      rimLightRef.current = null;
      glowMatRef.current = null;
      spectrumMatRef.current = null;

      renderer.dispose();
      if (renderer.domElement.parentNode === container) {
        container.removeChild(renderer.domElement);
      }
    };
  }, []);

  // Pause / resume WebGL rAF loop strictly according to `isActive`
  useEffect(() => {
    const el = mountRef.current as
      | (HTMLDivElement & { __ftStart?: () => void; __ftStop?: () => void })
      | null;
    if (!el) return;
    if (isActive) {
      el.__ftStart?.();
    } else {
      el.__ftStop?.();
    }
  }, [isActive]);

  const [c0, c1, c2] = palette;
  const displayTitle = track ? track.displayTitle || track.title : 'FlareTune';

  return (
    <div
      className="relative h-full w-full overflow-hidden"
      style={{
        background: `radial-gradient(ellipse at 50% 42%, rgba(${c0[0]},${c0[1]},${c0[2]},0.28) 0%, rgba(${c1[0]},${c1[1]},${c1[2]},0.16) 44%, rgba(${Math.round(
          c2[0] * 0.45
        )},${Math.round(c2[1] * 0.45)},${Math.round(c2[2] * 0.45)},0.96) 100%)`,
      }}
    >
      {/* Three.js WebGL2 Canvas Mount */}
      <div ref={mountRef} className="absolute inset-0 h-full w-full" />

      {/* Track Title Overlay (top-left subtle) */}
      <div
        key={track?.id ?? 'vinyl-idle'}
        className="ft-text-enter pointer-events-none absolute left-10 top-20 z-10 max-w-sm"
      >
        <h2 className="font-display truncate text-xl font-semibold tracking-tight text-white/95">
          {displayTitle}
        </h2>
        <p className="mt-0.5 truncate text-xs text-zinc-300/75">
          {track?.artist || '未知歌手'}
          {track?.album ? ` · ${track.album}` : ''}
        </p>
      </div>

      {/* Clean Floating Current Lyric Line above controls */}
      <div className="pointer-events-none absolute bottom-24 left-0 right-0 z-10 flex flex-col items-center px-8 text-center">
        {lyricFrame.isInterlude ? (
          showLyricInterludes ? (
            <InterludeDots
              progress={lyricFrame.interludeProgress}
              size="md"
              playing={status === 'playing'}
            />
          ) : null
        ) : lyricFrame.activeLine ? (
          <div
            key={`${track?.id ?? 'none'}:${lyricFrame.lineIndex}`}
            className="ft-lyric-line-enter max-w-3xl space-y-1"
          >
            <p className="font-display text-xl font-medium tracking-tight text-white/95 drop-shadow-[0_2px_12px_rgba(0,0,0,0.7)]">
              {lyricFrame.words && lyricFrame.words.length > 0
                ? lyricFrame.words.map((word, wIdx) => {
                    const pct =
                      wIdx < lyricFrame.activeWordIndex
                        ? 100
                        : wIdx === lyricFrame.activeWordIndex
                          ? Math.round(lyricFrame.wordProgress * 100)
                          : 0;
                    return (
                      <span
                        key={wIdx}
                        className="lyric-word-fill inline-block whitespace-pre"
                        style={{
                          backgroundImage: buildWordSweepGradient(pct, 0.38, 8),
                        }}
                      >
                        {word.text}
                      </span>
                    );
                  })
                : lyricFrame.activeLine.text}
            </p>
            {showTranslation && lyricFrame.translation && (
              <p className="text-sm text-white/65 drop-shadow-[0_1px_8px_rgba(0,0,0,0.75)]">
                {lyricFrame.translation}
              </p>
            )}
          </div>
        ) : null}
      </div>
    </div>
  );
});
