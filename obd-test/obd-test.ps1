# VAZ OBD test: PC <-> ELM327 (Bluetooth COM) <-> Masin. Yalniz OXUYUR.
# Istifade: obd-test.bat [COM5]   |   demo: obd-test-demo.bat
param([string]$Port, [switch]$Demo, [switch]$Vaz, [int]$Seconds = 0)

function D($id, $n, $u, $f, $fast) { @{ id = $id; n = $n; u = $u; f = $f; fast = $fast; v = $null } }
$PIDS = @()
$PIDS += D '0C' 'Dovr sayi'                       'dov/deq' { param($a, $b) ($a * 256 + $b) / 4 } $true
$PIDS += D '0D' 'Suret'                           'km/s'    { param($a) $a } $true
$PIDS += D '11' 'Drossel'                         '%'       { param($a) [Math]::Round($a * 100 / 255) } $true
$PIDS += D '04' 'Yuklenme'                        '%'       { param($a) [Math]::Round($a * 100 / 255) } $true
$PIDS += D '10' 'Hava serfi'                      'q/san'   { param($a, $b) [Math]::Round(($a * 256 + $b) / 100, 2) } $true
$PIDS += D '14' 'Lyambda 1 (katalizatordan evvel)' 'V'      { param($a) [Math]::Round($a / 200, 2) } $true
$PIDS += D '0E' 'Alovlanma bucagi'                'der'     { param($a) $a / 2 - 64 } $false
$PIDS += D '15' 'Lyambda 2 (katalizatordan sonra)' 'V'      { param($a) [Math]::Round($a / 200, 2) } $false
$PIDS += D '06' 'Qisamuddetli yanacaq korr.'      '%'       { param($a) [Math]::Round(($a - 128) * 100 / 128, 1) } $false
$PIDS += D '07' 'Uzunmuddetli yanacaq korr.'      '%'       { param($a) [Math]::Round(($a - 128) * 100 / 128, 1) } $false
$PIDS += D '05' 'Muherrik temperaturu'            'C'       { param($a) $a - 40 } $false
$PIDS += D '0F' 'Daxil olan hava temp.'           'C'       { param($a) $a - 40 } $false
$PIDS += D '03' 'Yanacaq sistemi'                 ''        { param($a) switch ($a) { 1 { 'aciq dovre: soyuq' } 2 { 'qapali dovre: lyambda' } 4 { 'aciq dovre: yuk' } 8 { 'aciq dovre: nasazliq' } 16 { 'qapali: nasazliq var' } default { "kod $a" } } } $false
$PIDS += D '1F' 'Muherrik isleyir'                'deq:san' { param($a, $b) $s = $a * 256 + $b; '{0}:{1:D2}' -f [int][Math]::Floor($s / 60), [int]($s % 60) } $false
$PIDS += D '21' 'MIL yananda gedilen yol'         'km'      { param($a, $b) $a * 256 + $b } $false

$ST = @{ id = @('--'); link = ''; mil = $null; dtcs = @(); volt = '--'; sup = '--'; ms = 0 }

function Line($txt, $c = 'Gray') { Write-Host ($txt.PadRight(78)) -f $c }
$script:top = -1
function Show {
  try {
    if ($script:top -lt 0) { $script:top = [Console]::CursorTop }
    [Console]::SetCursorPosition(0, $script:top)
  } catch { Write-Host '' }
  foreach ($l in $ST.id) { Line "ECU: $l" Cyan }
  Line $ST.link Green
  Line "Desteklenen PID-ler: $($ST.sup)" DarkGray
  if ($null -eq $ST.mil) { Line 'Check Engine (MIL): --' }
  elseif ($ST.mil) { Line "Check Engine (MIL): YANIR   Xetalar: $($ST.dtcs -join ', ')" Red }
  else { Line "Check Engine (MIL): sonuk   Xetalar: $(if ($ST.dtcs) { $ST.dtcs -join ', ' } else { 'yoxdur' })" Green }
  Line ''
  foreach ($p in $PIDS) { $v = if ($null -eq $p.v) { '--' } else { $p.v }; Line ('  {0,-34}{1,22} {2}' -f $p.n, $v, $p.u) Green }
  $maf = ($PIDS | Where-Object id -eq '10').v; $spd = ($PIDS | Where-Object id -eq '0D').v
  $lh = if ($null -ne $maf) { $maf * 3600 / (14.7 * 745) } else { $null }
  Line ('  {0,-34}{1,22} {2}' -f 'Serfiyyat (hesablanan)', $(if ($null -ne $lh) { '{0:N2}' -f $lh } else { '--' }), 'L/saat') Yellow
  Line ('  {0,-34}{1,22} {2}' -f 'Ani serfiyyat (hesablanan)', $(if ($null -ne $lh -and $spd -gt 3) { '{0:N1}' -f ($lh / $spd * 100) } else { '--' }), 'L/100 km') Yellow
  Line ('  {0,-34}{1,22}' -f 'Bort gerginliyi (adapter)', $ST.volt) Green
  Line ('  yenilendi: {0}   dovr: {1} ms' -f (Get-Date -f 'HH:mm:ss.f'), $ST.ms) DarkGray
}

function Cmd($sp, $c, $t = 3000) {
  $sp.DiscardInBuffer(); $sp.Write("$c`r")
  $sw = [Diagnostics.Stopwatch]::StartNew(); $r = ''
  while ($sw.ElapsedMilliseconds -lt $t) {
    $r += $sp.ReadExisting(); if ($r.Contains('>')) { break }; Start-Sleep -m 5
  }
  (($r -replace '[>\r\n]', ' ') -replace '\s+', ' ').Trim()
}
function Open($p) {
  $sp = New-Object IO.Ports.SerialPort $p, 38400, 'None', 8, 'One'
  $sp.ReadTimeout = 500; $sp.WriteTimeout = 2000; $sp.Open(); $sp
}
function Find {
  foreach ($p in [IO.Ports.SerialPort]::GetPortNames()) {
    Write-Host "  $p yoxlanir..." -NoNewline
    try {
      $sp = Open $p; $r = Cmd $sp 'ATZ' 4000
      if ($r -match 'ELM') { Write-Host ' ELM327 tapildi' -f Green; return $sp }
      $sp.Close(); Write-Host ' cavab yoxdur'
    } catch { Write-Host ' acilmadi' }
  }
  $null
}
function Hex2Ascii($h) { -join ([regex]::Matches($h, '..') | ForEach-Object { $c = [Convert]::ToInt32($_.Value, 16); if ($c -ge 32 -and $c -lt 127) { [char]$c } else { ' ' } }) -replace '\s+', ' ' }
function Q($sp, $p) {
  $r = (Cmd $sp ('01' + $p.id) 1000) -replace ' ', ''
  if ($r -match ('41' + $p.id + '((?:[0-9A-F]{2})+)')) {
    $by = @([regex]::Matches($matches[1], '..') | ForEach-Object { [Convert]::ToInt32($_.Value, 16) })
    $p.v = & $p.f $by[0] $by[1]
  } else { $p.v = $null }
}
function ReadDtc($sp) {
  $r = (Cmd $sp '0101' 1500) -replace ' ', ''
  if ($r -match '4101([0-9A-F]{2})') { $ST.mil = ([Convert]::ToInt32($matches[1], 16) -band 0x80) -ne 0 }
  $r = (Cmd $sp '03' 2000) -replace ' ', ''
  $ST.dtcs = @()
  if ($r -match '43((?:[0-9A-F]{4})+)') {
    foreach ($m in [regex]::Matches($matches[1], '....')) {
      $b1 = [Convert]::ToInt32($m.Value.Substring(0, 2), 16); if ($m.Value -eq '0000') { continue }
      $ST.dtcs += '{0}{1}{2:X}{3}' -f 'PCBU'[$b1 -shr 6], (($b1 -shr 4) -band 3), ($b1 -band 15), $m.Value.Substring(2)
    }
  }
}

$clock = [Diagnostics.Stopwatch]::StartNew()
function TimeUp { $Seconds -gt 0 -and $clock.Elapsed.TotalSeconds -ge $Seconds }

# ================= VAZ KWP2000 rejimi (21 01 bloku) =================
if ($Vaz) {
  # xerite: vaz-map.csv  (ad;ofset;bayt;formul;vahid), $x = bayt(lar)in deyeri (2 bayt: kicik bayt evvel)
  $MAP = @(Get-Content (Join-Path $PSScriptRoot 'vaz-map.csv') | Where-Object { $_ -and $_ -notmatch '^\s*#' } | ConvertFrom-Csv -Delimiter ';' | ForEach-Object {
    $_ | Add-Member f ([scriptblock]::Create("param(`$x) $($_.formul)")) -PassThru })
  $chg = @{}; $prev = $null; $script:top = -1

  function VazVals($b) {
    foreach ($m in $MAP) {
      $o = [int]$m.ofset
      if ($o + [int]$m.bayt -gt $b.Count) { $v = '--' }
      else { $x = if ($m.bayt -eq '2') { $b[$o] + 256 * $b[$o + 1] } else { $b[$o] }; $v = & $m.f $x }
      '  {0,-32}{1,10} {2,-8} [{3}]' -f $m.ad, $v, $m.vahid, $m.ofset
    }
  }
  function ShowVaz($b) {
    try {
      if ($script:top -lt 0) { $script:top = [Console]::CursorTop }
      [Console]::SetCursorPosition(0, $script:top)
    } catch { Write-Host '' }
    foreach ($l in $ST.id) { Line "ECU: $l" Cyan }
    Line $ST.link Green
    if ($ST.dtcs) { Line "Xetalar (VAZ): $($ST.dtcs -join ', ')" Red } else { Line 'Xetalar (VAZ): yoxdur' Green }
    Line "Blok 21 01: $($b.Count) bayt   xerite: vaz-map.csv (YOXLANMAYIB, real ECU ile tutusdurun)" DarkGray
    Line ''
    foreach ($l in (VazVals $b)) { Line $l Green }
    Line ''
    Line '  Xam bloklar (sari = son 1 saniyede deyisib):' DarkGray
    $now = $clock.Elapsed.TotalSeconds
    for ($r = 0; $r -lt $b.Count; $r += 16) {
      Write-Host ('  {0:D2}: ' -f $r) -NoNewline -f DarkGray
      for ($i = $r; $i -lt [Math]::Min($r + 16, $b.Count); $i++) {
        if ($prev -and $i -lt $prev.Count -and $prev[$i] -ne $b[$i]) { $chg[$i] = $now }
        $c = if ($chg.ContainsKey($i) -and $now - $chg[$i] -lt 1) { 'Yellow' } else { 'Gray' }
        Write-Host ('{0:X2} ' -f $b[$i]) -NoNewline -f $c
      }
      Write-Host ''.PadRight(20)
    }
    $script:prev = $b
    Line ('  yenilendi: {0}   dovr: {1} ms' -f (Get-Date -f 'HH:mm:ss.f'), $ST.ms) DarkGray
  }
  function HexBytes($h) { @([regex]::Matches($h, '..') | ForEach-Object { [Convert]::ToInt32($_.Value, 16) }) }

  if ($Demo) {
    Write-Host 'VAZ KWP rejimi  (DEMO: saxta melumat)  (Ctrl+C = cixis)' -f Cyan
    $ST.id = @('2111-1411020-81 (demo)  proqram J7ES-DEMO')
    $ST.link = '[PC<->ELM] OK  COM5   [ELM<->ECU] OK  KWP2000 fiziki: 81 10 F1, sessiya 10 81'
    $ST.dtcs = @('P0505'); $t = 0; $rnd = New-Object Random
    while (-not (TimeUp)) {
      $sw = [Diagnostics.Stopwatch]::StartNew(); $t += 0.1
      $s = [Math]::Pow([Math]::Max(0, [Math]::Sin($t / 2)), 2)
      $rpm = 800 + 2200 * $s + $rnd.Next(-12, 13)
      $w = { param($v) [int]$v -band 255; ([int]$v -shr 8) -band 255 }
      $b = @(0x41, (95 + 40), [int](4 + 70 * $s), [int]($rpm / 40), 80, [int](32 + 25 * $s), [int]((13 + 18 * $s) * 2), [int](55 * $s), (141 + $rnd.Next(-1, 2)), [int](100 + 76 * [Math]::Sin($t * 6)))
      $b += & $w ((2.7 + 7 * $s) * 125); $b += & $w ((9.5 + 150 * $s) * 10); $b += & $w ((98 + 320 * $s) * 10); $b += & $w ((0.75 + 17.7 * $s) * 50)
      $b += @([int](15 * [Math]::Max(0, $s - 0.85) / 0.15), 133, (31 + 40))
      $b += @(0..18 | ForEach-Object { (0x10 + $_ * 7) % 256 })
      ShowVaz $b
      $ST.ms = [Math]::Max(100, $sw.ElapsedMilliseconds)
      Start-Sleep -m ([Math]::Max(0, 100 - $sw.ElapsedMilliseconds))
    }
    return
  }

  Write-Host 'VAZ KWP rejimi  (yalniz oxuma)  (Ctrl+C = cixis)' -f Cyan
  while (-not (TimeUp)) {
    $sp = $null
    try {
      if ($Port) { $sp = Open $Port; Cmd $sp 'ATZ' 4000 | Out-Null } else { $sp = Find }
      if (-not $sp) { throw 'ELM327 tapilmadi' }
      'ATE0', 'ATL0', 'ATS0', 'ATH0' | ForEach-Object { Cmd $sp $_ | Out-Null }
      $ok = $false
      foreach ($pr in '5', '4') {
        Cmd $sp "ATSP$pr" | Out-Null; Cmd $sp 'ATSH8110F1' | Out-Null; Cmd $sp 'ATWM8110F13E' | Out-Null
        $r = (Cmd $sp '1081' 8000) -replace ' ', ''
        if ($r -match '5081') { $ok = $true; break }
        Write-Host "  ATSP$pr sessiya 10 81 cavabi: $r" -f DarkGray
      }
      if (-not $ok) { Write-Host '[ELM<->ECU] YOX  VAZ protokolu cavab vermedi. 5 san sonra yeniden' -f Yellow; Start-Sleep 5; continue }
      $ST.link = "[PC<->ELM] OK  $($sp.PortName)   [ELM<->ECU] OK  KWP2000 ATSP$pr, 81 10 F1"
      $r = (Cmd $sp '1A80' 3000) -replace ' ', ''
      $ST.id = @(if ($r -match '5A80([0-9A-F]+)') { (Hex2Ascii $matches[1]).Trim() } else { "1A80 cavabi: $r" })
      $script:top = -1; $fail = 0; $tD = -99
      while ($fail -lt 3 -and -not (TimeUp)) {
        $sw = [Diagnostics.Stopwatch]::StartNew()
        $now = $clock.Elapsed.TotalSeconds
        if ($now - $tD -gt 10) {
          $r = (Cmd $sp '1800FF00' 2000) -replace ' ', ''; $ST.dtcs = @()
          if ($r -match '58[0-9A-F]{2}((?:[0-9A-F]{6})*)') {
            foreach ($m in [regex]::Matches($matches[1], '......')) {
              $b1 = [Convert]::ToInt32($m.Value.Substring(0, 2), 16)
              $ST.dtcs += '{0}{1}{2:X}{3}' -f 'PCBU'[$b1 -shr 6], (($b1 -shr 4) -band 3), ($b1 -band 15), $m.Value.Substring(2, 2)
            }
          }
          $tD = $now
        }
        $r = (Cmd $sp '2101' 1500) -replace ' ', ''
        if ($r -match '6101([0-9A-F]+)') { $fail = 0; $ST.ms = $sw.ElapsedMilliseconds; ShowVaz (HexBytes $matches[1]) }
        else { $fail++; Write-Host "21 01 cavabi: $r" -f Yellow }
        Start-Sleep -m ([Math]::Max(0, 100 - $sw.ElapsedMilliseconds))
      }
      Write-Host '[ELM<->ECU] ITDI - yeniden qosulur' -f Red
    } catch {
      Write-Host "[PC<->ELM]    YOX  $($_.Exception.Message)  3 san sonra yeniden" -f Red
      Start-Sleep 3
    } finally {
      if ($sp -and $sp.IsOpen) { $sp.Close() }
    }
  }
  return
}

# ---------------- DEMO ----------------
if ($Demo) {
  Write-Host 'VAZ OBD test  (DEMO: saxta melumat)  (Ctrl+C = cixis)' -f Cyan
  Write-Host '  COM5 yoxlanir... ELM327 tapildi' -f Green
  $ST.id = @('Yanvar 7.2 (demo)', 'Hisse nomresi: 2111-1411020-81 (demo)', 'Proqram versiyasi: J7ES-DEMO')
  $ST.link = '[PC<->ELM] OK  COM5 ELM327 v2.1   [ELM<->Masin] OK  ISO 14230-4 (KWP FAST)'
  $ST.sup = '01 03 04 05 06 07 0C 0D 0E 0F 10 11 13 14 15 1C 1F 20 21'
  $ST.mil = $true; $ST.dtcs = @('P0505')
  $t = 0; $temp = 86.0; $rnd = New-Object Random
  while (-not (TimeUp)) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $t += 0.1; $j = { param($x) ($rnd.NextDouble() - 0.5) * 2 * $x }
    $s = [Math]::Pow([Math]::Max(0, [Math]::Sin($t / 2)), 2)   # 0 = bos gedis, 1 = tam qaz
    $open = $s -gt 0.85; $temp = [Math]::Min(96, $temp + 0.01)
    $val = @{
      '0C' = [int](800 + 2200 * $s + (& $j 12)); '0D' = [int](55 * $s); '11' = [int](4 + 70 * $s); '04' = [int](22 + 60 * $s)
      '10' = [Math]::Round(2.7 + 38 * $s + (& $j 0.1), 2)
      '14' = if ($open) { 0.86 } else { [Math]::Round(0.5 + 0.38 * [Math]::Sin($t * 6), 2) }
      '0E' = [Math]::Round(13 + 18 * $s - $(if ($open) { 6 } else { 0 }), 1); '15' = [Math]::Round(0.66 + (& $j 0.02), 2)
      '06' = if ($open) { 0 } else { [Math]::Round(3 * [Math]::Sin($t * 1.3), 1) }; '07' = 4.7
      '05' = [int]$temp; '0F' = 31; '03' = if ($open) { 'aciq dovre: yuk' } else { 'qapali dovre: lyambda' }
      '1F' = '{0}:{1:D2}' -f [int][Math]::Floor((754 + $t) / 60), [int]((754 + $t) % 60); '21' = 37
    }
    foreach ($p in $PIDS) { $p.v = $val[$p.id] }
    $ST.volt = '{0:N1}V' -f (14.1 + (& $j 0.05))
    Show
    $ST.ms = [Math]::Max(100, $sw.ElapsedMilliseconds)
    Start-Sleep -m ([Math]::Max(0, 100 - $sw.ElapsedMilliseconds))
  }
  return
}

# ---------------- REAL ----------------
Write-Host 'VAZ OBD test  (Ctrl+C = cixis)' -f Cyan
while (-not (TimeUp)) {
  $sp = $null
  try {
    if ($Port) { $sp = Open $Port; Cmd $sp 'ATZ' 4000 | Out-Null } else { $sp = Find }
    if (-not $sp) { throw 'ELM327 tapilmadi' }
    'ATE0', 'ATL0', 'ATS0', 'ATH0' | ForEach-Object { Cmd $sp $_ | Out-Null }
    $elm = Cmd $sp 'ATI'
    Write-Host "[PC<->ELM]    OK  $($sp.PortName)  $elm" -f Green

    $car = $false
    foreach ($pr in '0', '5', '4', '3') {
      Cmd $sp "ATSP$pr" | Out-Null
      if ((Cmd $sp '0100' 10000) -match '4100') { $car = $true; break }
      Write-Host "  protokol ATSP$pr : cavab yoxdur" -f DarkGray
    }
    if (-not $car) { Write-Host '[ELM<->Masin] YOX  (acar ON-dadir?)  5 san sonra yeniden' -f Yellow; Start-Sleep 5; continue }
    $proto = Cmd $sp 'ATDP'
    $ST.link = "[PC<->ELM] OK  $($sp.PortName) $elm   [ELM<->Masin] OK  $proto"

    # desteklenen PID-ler
    $sup = @()
    foreach ($b in '00', '20', '40') {
      $r = (Cmd $sp "01$b" 2000) -replace ' ', ''
      if ($r -match "41$b([0-9A-F]{8})") {
        $bits = [Convert]::ToUInt32($matches[1], 16)
        for ($i = 0; $i -lt 32; $i++) { if ($bits -band ([uint32]1 -shl (31 - $i))) { $sup += '{0:X2}' -f ([Convert]::ToInt32($b, 16) + $i + 1) } }
      }
    }
    $ST.sup = if ($sup) { $sup -join ' ' } else { 'bilinmir' }
    $use = if ($sup) { @($PIDS | Where-Object { $sup -contains $_.id }) } else { $PIDS }

    # ECU identifikasiyasi: OBD Mode 09, sonra KWP2000 1A80 (yalniz oxuma)
    $ST.id = @()
    $r = (Cmd $sp '0902' 2000) -replace ' ', ''; if ($r -match '4902(?:01)?([0-9A-F]+)') { $ST.id += 'VIN: ' + (Hex2Ascii $matches[1]).Trim() }
    $r = (Cmd $sp '090A' 2000) -replace ' ', ''; if ($r -match '490A(?:01)?([0-9A-F]+)') { $ST.id += 'Ad: ' + (Hex2Ascii $matches[1]).Trim() }
    if ($proto -match '14230') {
      Cmd $sp 'ATSH8110F1' | Out-Null
      $r = (Cmd $sp '1A80' 3000) -replace ' ', ''
      if ($r -match '5A80([0-9A-F]+)') { $ST.id += 'KWP: ' + (Hex2Ascii $matches[1]).Trim() } else { $ST.id += "KWP 1A80 cavabi: $r" }
      Cmd $sp 'ATSHC133F1' | Out-Null
    }
    if (-not $ST.id) { $ST.id = @('identifikasiya alinmadi') }

    ReadDtc $sp; $ST.volt = Cmd $sp 'ATRV'
    $fast = @($use | Where-Object fast); $slow = @($use | Where-Object { -not $_.fast })
    $script:top = -1; $fail = 0; $k = 0; $tV = 0; $tD = 0
    while ($fail -lt 3 -and -not (TimeUp)) {
      $sw = [Diagnostics.Stopwatch]::StartNew()
      foreach ($p in $fast) { Q $sp $p }
      if ($slow) { Q $sp $slow[$k % $slow.Count]; $k++ }
      $now = $clock.Elapsed.TotalSeconds
      if ($now - $tV -gt 2) { $ST.volt = Cmd $sp 'ATRV'; $tV = $now }
      if ($now - $tD -gt 15) { ReadDtc $sp; $tD = $now }
      if ($null -eq ($PIDS | Where-Object id -eq '0C').v) { $fail++ } else { $fail = 0 }
      $ST.ms = $sw.ElapsedMilliseconds
      Show
      Start-Sleep -m ([Math]::Max(0, 100 - $sw.ElapsedMilliseconds))
    }
    Write-Host '[ELM<->Masin] ITDI - yeniden qosulur' -f Red
  } catch {
    Write-Host "[PC<->ELM]    YOX  $($_.Exception.Message)  3 san sonra yeniden" -f Red
    Start-Sleep 3
  } finally {
    if ($sp -and $sp.IsOpen) { $sp.Close() }
  }
}
