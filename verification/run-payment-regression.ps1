$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
New-Item -ItemType Directory -Force "$PSScriptRoot/minelab/lib", "$PSScriptRoot/minelab/plugins/.libraries" | Out-Null
Copy-Item 'D:/MineLab-RS/lib/*.jar' "$PSScriptRoot/minelab/lib/" -Force
$jars = @((Get-ChildItem "$root/build/libs" -Filter '*.jar' | Where-Object Name -NotLike '*plain*' | Select-Object -First 1).FullName)
$jars += (Get-ChildItem "$PSScriptRoot/minelab/lib" -Filter '*.jar').FullName
foreach ($name in @('kotlin-stdlib-1.9.23.jar','json-20240303.jar','ExcellentEconomy-2.8.0.jar','joml-1.10.8.jar','HikariCP-5.1.0.jar','h2-2.2.224.jar')) {
  Copy-Item "D:/MineLab-RS/plugins/.libraries/$name" "$PSScriptRoot/minelab/plugins/.libraries/$name" -Force
  $jars += "$PSScriptRoot/minelab/plugins/.libraries/$name"
}
$cp = $jars -join ';'
& "$env:JAVA_HOME/bin/javac.exe" -cp $cp -d $PSScriptRoot "$PSScriptRoot/PaymentRegression.java"
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
$ErrorActionPreference = 'Continue'
& "$env:JAVA_HOME/bin/java.exe" -cp "$PSScriptRoot;$cp" PaymentRegression 2>&1 | Tee-Object "$PSScriptRoot/results.txt"
exit $LASTEXITCODE
