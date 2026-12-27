#version 450

// liteBlue - CRT shader for liteBlue (RetroArch, Vulkan / slang).
//
// liteBlue is a straight CONVERSION to Vulkan (slang) of the GLSL shader
// "fakelottes-geom-mini" from libretro/glsl-shaders (crt/shaders/fakelottes-geom-mini.glsl):
//   "Hack together of fakelottes (shadowmask and curvature) and fake-CRT-geom
//    (smooth border and corners) by Rogalian aka cools". Its shadow mask and
//   curvature come from fakelottes by hunterk, lifted from crt-lottes by Timothy Lottes.
// All credit for the look goes to them. The maths, settings and defaults are unchanged;
// only what slang needs was changed:
//   - slang has no padded textures, so the TextureSize/InputSize scale is 1.
//   - Vulkan's gl_FragCoord starts at the top; it is flipped so the mask
//     pattern lines up exactly as in GL.

////////////////////////////////////////////////////////////////////
////////////////////////////  SETTINGS  ////////////////////////////
/////  comment these lines to disable effects and gain speed  //////
////////////////////////////////////////////////////////////////////

#define MASK // fancy, expensive phosphor mask effect
#define CURVATURE // applies barrel distortion to the screen
#define BORDER // border + rounded corners

////////////////////////////////////////////////////////////////////
//////////////////////////  END SETTINGS  //////////////////////////
////////////////////////////////////////////////////////////////////

layout(push_constant) uniform Push
{
	vec4 SourceSize;
	vec4 OriginalSize;
	vec4 OutputSize;
	uint FrameCount;
	float shadowMask;
	float warpX;
	float warpY;
	float maskDark;
	float maskLight;
	float crt_gamma;
	float monitor_gamma;
	float bsmooth;
	float a_corner;
} params;

#pragma parameter shadowMask "shadowMask" 1.0 0.0 4.0 1.0
#pragma parameter warpX "warpX" 0.031 0.0 0.125 0.01
#pragma parameter warpY "warpY" 0.041 0.0 0.125 0.01
#pragma parameter maskDark "maskDark" 0.5 0.0 2.0 0.1
#pragma parameter maskLight "maskLight" 1.5 0.0 2.0 0.1
#pragma parameter crt_gamma "CRT Gamma" 2.5 1.0 4.0 0.05
#pragma parameter monitor_gamma "Monitor Gamma" 2.2 1.0 4.0 0.05
#pragma parameter bsmooth "Border Smoothness" 600.0 40.0 600.0 10.0
#pragma parameter a_corner "Corner Roundness" 0.02 0.0 0.2 0.01

#define shadowMask params.shadowMask
#define warpX params.warpX
#define warpY params.warpY
#define maskDark params.maskDark
#define maskLight params.maskLight
#define crt_gamma params.crt_gamma
#define monitor_gamma params.monitor_gamma
#define bsmooth params.bsmooth
#define a_corner params.a_corner

layout(std140, set = 0, binding = 0) uniform UBO
{
	mat4 MVP;
} global;

#pragma stage vertex
layout(location = 0) in vec4 Position;
layout(location = 1) in vec2 TexCoord;
layout(location = 0) out vec2 vTexCoord;

void main()
{
	gl_Position = global.MVP * Position;
	vTexCoord = TexCoord;
}

#pragma stage fragment
layout(location = 0) in vec2 vTexCoord;
layout(location = 0) out vec4 FragColor;
layout(set = 0, binding = 2) uniform sampler2D Source;

#ifdef CURVATURE
// Distortion of scanlines, and end of screen alpha.
vec2 Warp(vec2 pos)
{
	pos  = pos*2.0-1.0;
	pos *= vec2(1.0 + (pos.y*pos.y)*warpX, 1.0 + (pos.x*pos.x)*warpY);
	return pos*0.5 + 0.5;
}
#endif

#ifdef MASK
// Shadow mask.
vec4 Mask(vec2 pos)
{
	vec3 mask = vec3(maskDark, maskDark, maskDark);

	// Very compressed TV style shadow mask.
	if (shadowMask == 1.0)
	{
		float line = maskLight;
		float odd = 0.0;

		if (fract(pos.x*0.166666666) < 0.5) odd = 1.0;
		if (fract((pos.y + odd) * 0.5) < 0.5) line = maskDark;

		pos.x = fract(pos.x*0.333333333);

		if      (pos.x < 0.333) mask.r = maskLight;
		else if (pos.x < 0.666) mask.g = maskLight;
		else                    mask.b = maskLight;
		mask *= line;
	}

	// Aperture-grille.
	else if (shadowMask == 2.0)
	{
		pos.x = fract(pos.x*0.333333333);

		if      (pos.x < 0.333) mask.r = maskLight;
		else if (pos.x < 0.666) mask.g = maskLight;
		else                    mask.b = maskLight;
	}

	else mask = vec3(1.0, 1.0, 1.0);

	return vec4(mask, 1.0);
}
#endif

#ifdef BORDER
float corner(vec2 coord)
{
	coord = min(coord, vec2(1.0) - coord);
	vec2 cdist = vec2(a_corner);
	coord = (cdist - min(coord, cdist));
	float dist = sqrt(dot(coord, coord));
	return clamp((cdist.x - dist)*bsmooth, 0.0, 1.0);
}
#endif

void main()
{
#ifdef CURVATURE
	vec2 pos = Warp(vTexCoord);
#else
	vec2 pos = vTexCoord;
#endif

#ifdef MASK
	// mask effects look bad unless applied in linear gamma space
	vec4 in_gamma  = vec4(crt_gamma, crt_gamma, crt_gamma, 1.0);
	vec4 out_gamma = vec4(1.0 / monitor_gamma, 1.0 / monitor_gamma, 1.0 / monitor_gamma, 1.0);
	vec4 res = pow(texture(Source, pos), in_gamma);
	// GL's gl_FragCoord starts at the bottom: flip to get the same pattern
	vec2 fc = vec2(gl_FragCoord.x, params.OutputSize.y - gl_FragCoord.y);
	res *= Mask(fc * 1.0001);
#else
	vec4 res = texture(Source, pos);
#endif

#ifdef CURVATURE
	// black outside the curved picture (same as the GLES path of the original)
	if (!(pos.x > 0.0001 && pos.x < 0.9999 && pos.y > 0.0001 && pos.y < 0.9999))
		res = vec4(0.0);
#endif

#ifdef BORDER
	if (a_corner > 0.0) res *= corner(pos);
#endif

#ifdef MASK
	// re-apply the gamma curve for the mask path
	FragColor = pow(res, out_gamma);
#else
	FragColor = res;
#endif
}
