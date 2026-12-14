import { fragmentSource } from './shader';
export function attachTide(canvas: HTMLCanvasElement) {
  const context = canvas.getContext('webgl', {
    alpha: false,
    antialias: false,
    depth: false,
    powerPreference: 'low-power',
  });
  if (!context) return;
  const gl = context;
  const layer = canvas.parentElement!;
  let playing = false;
  let visible = true;
  let frame = 0;
  let last = 0;
  let seconds = 0;
  const pointer = { x: 0, y: 0, targetX: 0, targetY: 0 };
  const vertexSource = `attribute vec2 position;
    varying vec2 uv;
    void main() {
      uv = position*.5+.5;
      gl_Position = vec4(position,0.,1.);
    }`;

  let uniforms: Record<string, WebGLUniformLocation | null> | undefined;
  let program: WebGLProgram | null = null;
  let buffer: WebGLBuffer | null = null;
  function compile(kind: number, source: string) {
    const shader = gl.createShader(kind);
    if (!shader) throw Error('Shader unavailable');
    gl.shaderSource(shader, source);
    gl.compileShader(shader);
    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS))
      throw Error(gl.getShaderInfoLog(shader) || 'Shader compilation failed');
    return shader;
  }
  function setup() {
    program = gl.createProgram();
    if (!program) throw Error('Program unavailable');
    const vertexSourceShader = compile(gl.VERTEX_SHADER, vertexSource);
    gl.attachShader(program, vertexSourceShader);
    gl.deleteShader(vertexSourceShader);
    const fragmentSourceShader = compile(gl.FRAGMENT_SHADER, fragmentSource);
    gl.attachShader(program, fragmentSourceShader);
    gl.deleteShader(fragmentSourceShader);
    gl.linkProgram(program);
    if (!gl.getProgramParameter(program, gl.LINK_STATUS))
      throw Error(gl.getProgramInfoLog(program) || 'Program linking failed');
    // biome-ignore lint/correctness/useHookAtTopLevel: This is a WebGL method.
    gl.useProgram(program);
    buffer = gl.createBuffer();
    gl.bindBuffer(gl.ARRAY_BUFFER, buffer);
    gl.bufferData(
      gl.ARRAY_BUFFER,
      new Float32Array([-1, -1, 3, -1, -1, 3]),
      gl.STATIC_DRAW,
    );
    const position = gl.getAttribLocation(program, 'position');
    gl.enableVertexAttribArray(position);
    gl.vertexAttribPointer(position, 2, gl.FLOAT, false, 0, 0);
    uniforms = Object.fromEntries(
      ['clock', 'cursor', 'resolution'].map((key) => [
        key,
        gl.getUniformLocation(program!, key),
      ]),
    );
  }
  function render() {
    if (!uniforms) return;
    gl.uniform1f(uniforms.clock, seconds);
    gl.uniform2f(uniforms.cursor, pointer.x, pointer.y);
    gl.uniform2f(uniforms.resolution, canvas.width, canvas.height);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
  }
  function resize() {
    if (!uniforms) return;
    const scale = Math.min(
      devicePixelRatio,
      1.5,
      1600 / Math.max(1, layer.clientWidth),
    );
    canvas.width = Math.max(1, Math.round(layer.clientWidth * scale));
    canvas.height = Math.max(1, Math.round(layer.clientHeight * scale));
    gl.viewport(0, 0, canvas.width, canvas.height);
    render();
  }
  function tick(now: number) {
    const elapsed = now - last;
    if (elapsed >= 1000 / 30 - 1) {
      seconds += Math.min(elapsed, 100) / 1000;
      last = now;
      pointer.x += (pointer.targetX - pointer.x) * 0.074;
      pointer.y += (pointer.targetY - pointer.y) * 0.074;
      render();
    }
    frame = requestAnimationFrame(tick);
  }

  function sync() {
    cancelAnimationFrame(frame);
    if (playing && uniforms && visible && !document.hidden) {
      last = performance.now();
      frame = requestAnimationFrame(tick);
    }
  }
  function fallback() {
    uniforms = undefined;
    layer.classList.remove('rendered');
    sync();
  }
  function init() {
    try {
      setup();
      resize();
      layer.classList.add('rendered');
      sync();
    } catch {
      fallback();
    }
  }
  function lost(event: Event) {
    event.preventDefault();
    fallback();
  }
  function move(event: PointerEvent) {
    if (!playing || event.pointerType !== 'mouse') return;
    pointer.targetX = (event.clientX / innerWidth) * 2 - 1;
    pointer.targetY = (event.clientY / innerHeight) * 2 - 1;
  }
  const resizeObserver = new ResizeObserver(resize);
  const visibility = new IntersectionObserver(([entry]) => {
    visible = entry.isIntersecting;
    sync();
  });
  resizeObserver.observe(layer);
  visibility.observe(layer);
  canvas.addEventListener('webglcontextlost', lost);
  canvas.addEventListener('webglcontextrestored', init);
  document.addEventListener('visibilitychange', sync);
  document.addEventListener('pointermove', move);
  init();
  return {
    play(enabled: boolean) {
      playing = enabled;
      sync();
    },
    dispose() {
      cancelAnimationFrame(frame);
      resizeObserver.disconnect();
      visibility.disconnect();
      canvas.removeEventListener('webglcontextlost', lost);
      canvas.removeEventListener('webglcontextrestored', init);
      document.removeEventListener('visibilitychange', sync);
      document.removeEventListener('pointermove', move);
      gl.deleteBuffer(buffer);
      gl.deleteProgram(program);
      layer.classList.remove('rendered');
    },
  };
}
