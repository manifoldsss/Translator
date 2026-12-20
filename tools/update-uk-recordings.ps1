# Refresh the British English title and checksum index. Run from the project root using PowerShell 7.
# https://commons.wikimedia.org/wiki/Category:British_English_pronunciation
$ErrorActionPreference='Stop'
$base='https://commons.wikimedia.org/w/api.php?action=query&format=json&formatversion=2&generator=categorymembers&gcmtitle=Category%3ABritish_English_pronunciation&gcmtype=file&gcmlimit=500&prop=imageinfo&iiprop=size%7Csha1'
$ua='WordLens/0.9.1 (https://github.com/manifoldsss/Translator)'

$uri=$base
$pages=@()
do {
    $resp=Invoke-RestMethod -Uri $uri -UserAgent $ua -TimeoutSec 30 -MaximumRetryCount 2 -RetryIntervalSec 3
    $pages+=$resp.query.pages
    $uri=$base
    if ($resp.continue) { foreach ($param in $resp.continue.PSObject.Properties) { $uri+='&'+$param.Name+'='+[uri]::EscapeDataString($param.Value) } }
    Start-Sleep -Milliseconds 550
} while ($resp.continue)
if ($pages.Count -lt 1500) {throw 'Incomplete UK index'}
$index=@{}
foreach ($page in $pages) {
    $name=$page.title.Substring(5)
    if ($name -notmatch "^(?:En-(?:uk|gb)-|LL-Q1860 \(eng\)-[^-]+-)([A-Za-z]+(?:['-][A-Za-z]+)*)\.(ogg|oga|wav|opus)$") { continue }
    $key=$Matches[1].ToLowerInvariant()
    $info=$page.imageinfo[0]
    if ($info.size -gt 524288 -or $info.size -lt 50 -or $info.duration -gt 10 -or $info.sha1 -notmatch '^[0-9a-f]{40}$') { continue }
    $rank=if ($name -ceq "En-uk-$key.ogg") { 0 } elseif ($name -cmatch '^En-.+\.og[ag]$') { 1 } else { 2 }
    if (!$index.ContainsKey($key) -or $index[$key].rank -gt $rank) {
        $index[$key]=@{rank=$rank; line=($key,$name.Replace(" ","_"),$info.sha1 -join [char]9)}
    }
}
if ($index.Count -lt 2000) {throw 'Incomplete word index'}
$file=(Join-Path (Get-Location) 'app/src/main/assets/uk-recordings.tsv')
$lines=$index.Keys|Sort-Object -Culture en-US|ForEach-Object {$index[$_].line}
[System.IO.File]::WriteAllLines($file,[string[]]$lines,[System.Text.UTF8Encoding]::new($false))
$index.Count
