ObjC.import('Foundation');
function run(argv) {
  var out = [];
  var ranges = [[0x3400, 0x4DBF], [0x4E00, 0x9FFF]];
  for (var r = 0; r < ranges.length; r++) {
    for (var a = ranges[r][0]; a <= ranges[r][1]; a += 512) {
      var s = ''; var e = Math.min(a + 511, ranges[r][1]);
      for (var c = a; c <= e; c++) s += String.fromCharCode(c) + '\n';
      var t = $(s).stringByApplyingTransformReverse('Han-Latin', false);
      var p = ObjC.unwrap(t).split('\n');
      for (var i = 0; i <= e - a; i++) out.push((a + i).toString(16) + '\t' + (p[i] || ''));
    }
  }
  $(out.join('\n')).writeToFileAtomicallyEncodingError(argv[0], true, $.NSUTF8StringEncoding, null);
  return out.length;
}
