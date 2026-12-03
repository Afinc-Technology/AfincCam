package br.com.afinc.cam

// Os programas da placa de video (GLSL): vertices, copia da camera, desfoque e a imagem final.

internal val vsSrc = """
    attribute vec2 aPos; varying vec2 vUv;
    void main(){ vUv = aPos*0.5+0.5; gl_Position = vec4(aPos,0.0,1.0); }
"""

internal val fsCopy = """
    #extension GL_OES_EGL_image_external : require
    precision highp float;
    uniform samplerExternalOES uCam; uniform mat4 uSt; uniform vec3 uA; uniform vec3 uB; varying vec2 vUv;
    uniform float uTest; uniform vec2 uCells;
    void main(){ vec3 p = vec3(vUv,1.0); vec2 sc = vec2(dot(p,uA),dot(p,uB));
      if (uTest > 0.5) { vec2 g = floor(vUv * uCells); gl_FragColor = vec4(vec3(mod(g.x + g.y, 2.0) < 0.5 ? 0.74 : 0.46), 1.0); return; }
      gl_FragColor = texture2D(uCam, (uSt*vec4(sc,0.0,1.0)).xy); }
"""

internal val fsBlur = """
    precision highp float;
    uniform sampler2D uTex; uniform vec2 uDir; varying vec2 vUv;
    void main(){
      vec4 c = texture2D(uTex, vUv)*0.227027;
      c += (texture2D(uTex, vUv+uDir*1.3846)+texture2D(uTex, vUv-uDir*1.3846))*0.316216;
      c += (texture2D(uTex, vUv+uDir*3.2308)+texture2D(uTex, vUv-uDir*3.2308))*0.070270;
      gl_FragColor = c;
    }
"""

// Desfoque de fundo, passo 1: guarda so o fundo. Cada ponto sai multiplicado pelo quanto ele e fundo (e esse peso
// vai no alfa), para a pessoa nao "vazar" no borrao e formar um halo em volta dela.
internal val fsPre = """
    precision highp float;
    uniform sampler2D uTex; uniform sampler2D uMask; uniform float uMir; varying vec2 vUv;
    void main(){
      float m = smoothstep(0.25, 0.75, texture2D(uMask, vec2(mix(vUv.x, 1.0-vUv.x, uMir), 1.0-vUv.y)).r);
      float w = 1.0 - m;
      gl_FragColor = vec4(texture2D(uTex, vUv).rgb * w, w);
    }
"""

// Desfoque de fundo, passo 2: o borrao em disco de uma lente (e nao a nevoa de um desfoque comum). O raio cresce com
// a distancia ate a pessoa, como a profundidade de campo, e os pontos de luz pesam mais, formando as bolas de luz.
internal val fsBokeh = """
    precision highp float;
    uniform sampler2D uTex; uniform sampler2D uMask; uniform vec2 uRad; uniform float uMir; varying vec2 vUv;
    void main(){
      float wide = texture2D(uMask, vec2(mix(vUv.x, 1.0-vUv.x, uMir), 1.0-vUv.y)).a;
      float t = mix(0.60, 1.0, 1.0 - smoothstep(0.05, 0.50, wide));
      vec4 acc = vec4(0.0); float tot = 0.0;
      for (int i = 0; i < 44; i++) {
        float fi = float(i); float r = sqrt((fi + 0.5) / 44.0); float a = fi * 2.39996;
        vec4 s = texture2D(uTex, vUv + vec2(cos(a), sin(a)) * r * uRad * t);
        float l = s.a > 0.004 ? dot(s.rgb / s.a, vec3(0.299, 0.587, 0.114)) : 0.0;
        float k = 1.0 + 6.0 * pow(l, 6.0);
        acc += s * k; tot += k;
      }
      gl_FragColor = acc / tot;
    }
"""

internal val fsFinal = """
    #extension GL_OES_EGL_image_external : require
    precision highp float;
    uniform samplerExternalOES uCam; uniform sampler2D uBlur; uniform sampler2D uMask;
    uniform mat4 uSt; uniform float uBlurOn; uniform vec3 uBCS; uniform float uSharp; uniform vec2 uTexel;
    uniform vec3 uA; uniform vec3 uB; uniform float uMir; uniform float uPeak; uniform float uZebra; uniform float uFalse;
    uniform sampler2D uLut; uniform float uLutN; uniform float uLutOn; uniform float uFlat; uniform float uTest;
    varying vec2 vUv;
    // LUT 3D guardada como N fatias de azul lado a lado; interpola entre as duas fatias vizinhas
    vec3 lut3(vec3 c){
      float n = uLutN; float bz = c.b*(n-1.0); float b0 = floor(bz); float b1 = min(b0+1.0, n-1.0);
      vec2 uv = vec2((c.r*(n-1.0)+0.5)/(n*n), (c.g*(n-1.0)+0.5)/n);
      return mix(texture2D(uLut, vec2(uv.x+b0/n, uv.y)).rgb, texture2D(uLut, vec2(uv.x+b1/n, uv.y)).rgb, bz-b0);
    }
    vec2 src(vec2 o){ vec3 p = vec3(o,1.0); return vec2(dot(p,uA),dot(p,uB)); }
    // padrao de teste: um quadriculado cinza no lugar da imagem da camera (quadrados de 120 pontos da saida)
    vec3 cam(vec2 uv){
      if (uTest > 0.5) { vec2 g = floor(uv / (uTexel * 120.0)); return vec3(mod(g.x + g.y, 2.0) < 0.5 ? 0.74 : 0.46); }
      return texture2D(uCam, (uSt*vec4(src(uv),0.0,1.0)).xy).rgb;
    }
    // A mascara da pessoa e bem mais grossa que a imagem. Aqui ela e refinada pelo que a imagem mostra: cada vizinho
    // pesa pelo quanto a cor dele se parece com a deste ponto, entao a borda da mascara "encosta" no contorno real
    // (cabelo, fone, ombro) em vez de passar por cima dele.
    float person(vec2 uv, vec3 c0){
      float mir = uMir;
      vec2 mu = vec2(mix(uv.x, 1.0-uv.x, mir), 1.0-uv.y);
      float acc = texture2D(uMask, mu).r; float tot = 1.0;
      for (int i = 0; i < 8; i++) {
        float a = float(i) * 0.7853982; float rr = (i - (i/2)*2 == 0) ? 5.0 : 10.0;
        vec2 o = vec2(cos(a), sin(a)) * rr * uTexel;
        vec3 d = cam(uv + o) - c0;
        float w = exp(-dot(d, d) * 60.0);
        acc += w * texture2D(uMask, vec2(mix(uv.x+o.x, 1.0-uv.x-o.x, mir), 1.0-uv.y-o.y)).r; tot += w;
      }
      return acc / tot;
    }
    void main(){
      vec3 c = cam(vUv);
      float edge = 0.0;
      if (uSharp > 0.001 || uPeak > 0.5) {
        vec3 n = cam(vUv+vec2(uTexel.x,0.0))+cam(vUv-vec2(uTexel.x,0.0))+cam(vUv+vec2(0.0,uTexel.y))+cam(vUv-vec2(0.0,uTexel.y));
        edge = length(c*4.0-n);
        c = c + (c*4.0-n)*uSharp*0.6;
      }
      if (uBlurOn > 0.5) {
        float m = smoothstep(0.30, 0.70, person(vUv, cam(vUv)));
        vec4 bl = texture2D(uBlur, vUv);                    // so o fundo, com o peso no alfa
        c = mix(bl.a > 0.02 ? bl.rgb / bl.a : c, c, m);
      }
      if (uFlat > 0.5) { vec3 lin = pow(clamp(c,0.0,1.0), vec3(2.2)); c = 0.09 + 0.83*log(1.0+8.0*lin)/2.1972246; }
      c += uBCS.x*0.25;
      c = (c-0.5)*(1.0+uBCS.y)+0.5;
      float l = dot(c, vec3(0.299,0.587,0.114));
      c = mix(vec3(l), c, 1.0+uBCS.z);
      vec3 o = clamp(c,0.0,1.0);
      if (uLutOn > 0.5) o = lut3(o);
      if (uFalse > 0.5) {
        float fl = dot(o, vec3(0.299,0.587,0.114));
        vec3 fc = vec3(fl);
        if (fl < 0.02) fc = vec3(0.45,0.0,0.60);
        else if (fl < 0.10) fc = vec3(0.10,0.25,0.90);
        else if (fl > 0.38 && fl < 0.44) fc = vec3(0.10,0.75,0.20);
        else if (fl > 0.52 && fl < 0.58) fc = vec3(1.0,0.55,0.65);
        else if (fl > 0.97) fc = vec3(0.95,0.10,0.10);
        else if (fl > 0.90) fc = vec3(1.0,0.90,0.10);
        o = fc;
      }
      if (uZebra > 0.5 && dot(o, vec3(0.299,0.587,0.114)) > uZebra) {
        float st = step(0.5, fract((gl_FragCoord.x + gl_FragCoord.y) / 14.0));
        o = mix(o, vec3(st), 0.8);
      }
      if (uPeak > 0.5 && edge > 0.20) o = mix(o, vec3(0.20,1.0,0.35), 0.85);
      gl_FragColor = vec4(o,1.0);
    }
"""
