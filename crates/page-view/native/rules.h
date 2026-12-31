// WebKit content blockers have a restricted regular expression language.
#define LOCAL(s) ",{\"trigger\":{\"url-filter\":\"^" s ":\"},\"action\":{\"type\":\"ignore-previous-rules\"}}"
#define OFFLINE "[{\"trigger\":{\"url-filter\":\".*\"},\"action\":{\"type\":\"block\"}}" LOCAL("data") LOCAL("about") LOCAL("blob") "]"
