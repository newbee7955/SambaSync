package com.sambasync.tool.data.local

import androidx.room.TypeConverter
import com.sambasync.tool.data.model.*

/**
 * Room类型转换器
 * 用于枚举类型的存储和读取
 */
class Converters {
    
    // FileLocation
    @TypeConverter
    fun fromFileLocation(value: FileLocation): String {
        return value.name
    }
    
    @TypeConverter
    fun toFileLocation(value: String): FileLocation {
        return FileLocation.valueOf(value)
    }
    
    // SyncLogStatus
    @TypeConverter
    fun fromSyncLogStatus(value: SyncLogStatus): String {
        return value.name
    }
    
    @TypeConverter
    fun toSyncLogStatus(value: String): SyncLogStatus {
        return SyncLogStatus.valueOf(value)
    }
    
    // FileOperationType
    @TypeConverter
    fun fromFileOperationType(value: FileOperationType): String {
        return value.name
    }
    
    @TypeConverter
    fun toFileOperationType(value: String): FileOperationType {
        return FileOperationType.valueOf(value)
    }
    
    // OperationResult
    @TypeConverter
    fun fromOperationResult(value: OperationResult): String {
        return value.name
    }
    
    @TypeConverter
    fun toOperationResult(value: String): OperationResult {
        return OperationResult.valueOf(value)
    }
    
    // FileCompareStrategy
    @TypeConverter
    fun fromFileCompareStrategy(value: FileCompareStrategy): String {
        return value.name
    }
    
    @TypeConverter
    fun toFileCompareStrategy(value: String): FileCompareStrategy {
        return try {
            FileCompareStrategy.valueOf(value)
        } catch (e: Exception) {
            FileCompareStrategy.STANDARD // 默认值
        }
    }
}
