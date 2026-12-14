export const fragmentSource = `precision highp float;
varying vec2 uv;
uniform float clock;
uniform vec2 cursor;
uniform vec2 resolution;

float grain(vec2 p) {
    vec3 a = fract(vec3(p.xyx) * .1031);
    a += dot(a, a.yzx + 33.33);
    return fract((a.x + a.y) * a.z);
}

// Each band has a bright folded edge, a soft veil and a bundle of light filaments.
float ribbon(float d, float width, float x, float phase) {
    float v = d / width;
    float fade = exp(-abs(v) * 2.8);
    float a = smoothstep(-.009, .02, v);
    float band = a * (.42 * fade + .24 * exp(-v*v*2.7));
    float strand = v * 97. + 2.2 * sin(7.5*x + phase + v*3.) + phase;
    float lines = pow(.5+.5*cos(strand), 10.) + .42*pow(.5+.5*cos(1.48*strand+phase), 7.);
    float filament = lines * smoothstep(.042,.12,width) * .19 * a * fade;
    return band + filament + .24*exp(-abs(d)*30.) + .34*exp(-abs(d)*345.);
}

void main() {
    vec2 p = vec2(uv.x,1.-uv.y);
    float t = clock*.34;
    float x = p.x + cursor.x*.016;
    float y = p.y + cursor.y*.027;
    float wing = smoothstep(.08,.47,abs(x-.50));
    float turn = sin(t*.82+x*6.28);
    float crest = .25 + .215*sin(4.85*x-.94) + .048*sin(10.2*x+t*.9) + .028*turn;
    float back = .32 + .115*sin(8.7*x-2.85+t*.73) - .055*cos(12.*x+t);
    float under = .54 + .17*sin(5.3*x-1.6+t*.67) + .045*sin(16.*x-t);
    float w = .205 + .123*cos(7.4*x + .85*t);
    vec3 blue = vec3(.005,.36,.95);
    vec3 teal = vec3(.025,.85,.85);
    vec3 mint = vec3(.42,.97,.72);
    vec3 hue = mix(blue,teal,smoothstep(.04,.77,x+.08*turn));
    hue = mix(hue,mint,smoothstep(.73,1.05,x+.055*turn));
    vec3 color = vec3(.029,.044,.068);
    color += vec3(.008,.045,.095)*exp(-4.*abs(y-.21));
    color += hue * .18 * exp(-6.*abs(y-crest));
    float veil = .17+.83*wing;
    color += veil * mix(blue,teal,smoothstep(.35,.91,x)) * ribbon(back-y,.13+.07*sin(8.*x-t),x,-t) * .38;
    color += veil * hue * ribbon(y-crest,w,x,t) * .79;
    color += veil * mix(blue,mint,smoothstep(.3,1.2,x)) * ribbon(under-y,.23+.08*turn,x,t*.7) * .39;
    color += (grain(floor(p*resolution))-.5)*.021;
    float top = smoothstep(.0,.155,p.y);
    color = mix(vec3(.026,.048,.083),color,.44+.56*top);
    color = mix(color, vec3(.0353,.0471,.0627),smoothstep(.48,.97,p.y));
    gl_FragColor = vec4(color,1.);
}`;
