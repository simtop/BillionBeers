object FeaturePairs {
  fun sharedFeaturePairViolations(
    androidFeatureNames: Set<String>,
    sharedFeatureNames: Set<String>,
  ): List<String> =
    buildList {
      (androidFeatureNames - sharedFeatureNames).sorted().forEach { name ->
        add(":feature:$name has no matching :shared:$name module")
      }
      (sharedFeatureNames - androidFeatureNames).sorted().forEach { name ->
        add(":shared:$name has no matching :feature:$name module")
      }
    }

  fun isSameNameFeaturePair(sourcePath: String, targetPath: String): Boolean {
    if (!sourcePath.startsWith(":feature:") || !targetPath.startsWith(":shared:")) return false
    val featureName = sourcePath.removePrefix(":feature:")
    val sharedName = targetPath.removePrefix(":shared:")
    return ':' !in featureName && ':' !in sharedName && featureName == sharedName
  }
}
