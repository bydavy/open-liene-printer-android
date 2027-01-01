# R8 shrinks unused code but must not rename anything: tester reports and
# Diagnostics logs (README#tests) quote class and method names, and this
# project has no crash-reporting service to map obfuscated names back.
-dontobfuscate
