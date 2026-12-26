'use strict';
const fs = require('node:fs');
const vm = require('node:vm');
const assert = require('node:assert/strict');
const source = fs.readFileSync('professional/BrowserActivity.java', 'utf8');
const declaration = source.match(/private static final String VISIBLE_MEDIA_SCRIPT\s*=([\s\S]+?);\s*\n\s*private void chooseVisibleMedia/);
assert.ok(declaration, 'Find the actual browser script');
const script = [...declaration[1].matchAll(/"(?:[^"\\]|\\.)*"/g)].map(match => JSON.parse(match[0])).join('');
function video(options = {}) {
  return {
    currentSrc: options.currentSrc || '',
    mediaKeys: options.mediaKeys || null,
    getBoundingClientRect() { return {width: options.hidden ? 0 : 320, height: 180}; },
    getAttribute(name) { return options[name] || null; },
    querySelectorAll() { return options.sources || []; }
  };
}
const videos = [
  video({currentSrc:'https://cdn.example.test/clip.mp4',sources:[{src:'https://cdn.example.test/stream.m3u8',type:'application/vnd.apple.mpegurl'}]}),
  video({src:'/relative.webm'}),
  video({currentSrc:'https://cdn.example.test/hidden.mp4',hidden:true}),
  video({currentSrc:'https://cdn.example.test/protected.mp4',mediaKeys:{}}),
  video({currentSrc:'blob:https://example.test/1',sources:[{src:'https://cdn.example.test/behind-blob.mp4'}]}),
  video({src:'http://example.test/cleartext.mp4'}),
  video({src:'https://user:secret@example.test/credential.mp4'})
];
const links = [
  {href:'https://another.example.test/file.mp4',type:'video/mp4',getBoundingClientRect(){return {width:100,height:20};}},
  {href:'https://example.test/hide.mp4',getBoundingClientRect(){return {width:0,height:0};}}
];
const document = {
  baseURI:'https://example.test/page',
  querySelectorAll(selector) {return selector==='video' ? videos : links;}
};
const result = vm.runInNewContext(script,{document,URL,getComputedStyle(){return {visibility:'visible',display:'block'};}});
const urls = JSON.parse(JSON.stringify(result)).map(x=>x.url);
assert.deepEqual(urls, [
  'https://cdn.example.test/clip.mp4',
  'https://cdn.example.test/stream.m3u8',
  'https://example.test/relative.webm',
  'https://another.example.test/file.mp4'
]);
assert.equal(result[1].type,'application/vnd.apple.mpegurl');
assert.equal(result[3].video,false);
assert.equal(result[0].video,true);
console.log('PASS: visible video, public stream, relative link, explicit download, and rejection of hidden, DRM, blob, HTTP and credential sources.');
