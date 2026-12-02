# Gera afinccam.ico com o mesmo desenho do icone do app Android (app/src/main/res/drawable/ic_launcher_fg.xml):
# o "a" branco e o ponto azul sobre o preto da Afinc. Rode de novo so se o desenho mudar.
Add-Type -AssemblyName System.Drawing
$sizes = 256, 128, 64, 48, 32, 24, 16
$pngs = foreach ($n in $sizes) {
    $bmp = New-Object System.Drawing.Bitmap $n, $n
    $g = [System.Drawing.Graphics]::FromImage($bmp)
    $g.SmoothingMode = 'AntiAlias'; $g.PixelOffsetMode = 'HighQuality'
    # fundo: quadrado de cantos arredondados
    $r = $n * 0.22
    $path = New-Object System.Drawing.Drawing2D.GraphicsPath
    $path.AddArc(0, 0, 2 * $r, 2 * $r, 180, 90); $path.AddArc($n - 2 * $r, 0, 2 * $r, 2 * $r, 270, 90)
    $path.AddArc($n - 2 * $r, $n - 2 * $r, 2 * $r, 2 * $r, 0, 90); $path.AddArc(0, $n - 2 * $r, 2 * $r, 2 * $r, 90, 90); $path.CloseFigure()
    $g.FillPath((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(11, 11, 12))), $path)
    # o desenho ocupa um quadro de 66 unidades centrado em (56, 57) no original de 108
    $s = $n / 66.0
    $x = { param($v) ($v - 56) * $s + $n / 2 }; $y = { param($v) ($v - 57) * $s + $n / 2 }
    $pen = New-Object System.Drawing.Pen ([System.Drawing.Color]::White), (7.5 * $s)
    $pen.StartCap = 'Round'; $pen.EndCap = 'Round'
    $g.DrawEllipse($pen, (& $x 31), (& $y 43), 28 * $s, 28 * $s)
    $g.DrawLine($pen, (& $x 59), (& $y 43), (& $x 59), (& $y 71))
    $g.FillEllipse((New-Object System.Drawing.SolidBrush ([System.Drawing.Color]::FromArgb(45, 107, 235))), (& $x 68), (& $y 51.5), 13 * $s, 13 * $s)
    $g.Dispose()
    $ms = New-Object System.IO.MemoryStream
    $bmp.Save($ms, [System.Drawing.Imaging.ImageFormat]::Png); $bmp.Dispose()
    , $ms.ToArray()
}
# arquivo .ico com as imagens em PNG
$out = New-Object System.IO.MemoryStream
$w = New-Object System.IO.BinaryWriter $out
$w.Write([uint16]0); $w.Write([uint16]1); $w.Write([uint16]$sizes.Count)
$offset = 6 + 16 * $sizes.Count
for ($i = 0; $i -lt $sizes.Count; $i++) {
    $n = $sizes[$i]; $b = if ($n -ge 256) { 0 } else { $n }
    $w.Write([byte]$b); $w.Write([byte]$b); $w.Write([byte]0); $w.Write([byte]0)
    $w.Write([uint16]1); $w.Write([uint16]32); $w.Write([uint32]$pngs[$i].Length); $w.Write([uint32]$offset)
    $offset += $pngs[$i].Length
}
foreach ($p in $pngs) { $w.Write($p) }
$file = Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) 'afinccam.ico'
[System.IO.File]::WriteAllBytes($file, $out.ToArray())
[System.IO.File]::WriteAllBytes((Join-Path (Split-Path -Parent $MyInvocation.MyCommand.Path) 'afinccam-256.png'), $pngs[0])
"icone: $file ($($out.Length) bytes)"
